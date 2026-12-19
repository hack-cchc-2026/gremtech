"""Optimizador de escenarios (MOTOR_MODO=real): busca el plan de menor riesgo con atraso bajo el límite.

Idea en una frase: probar cambios de hora de las tareas, simular cada plan con las mismas
jornadas sorteadas y quedarse con el que baja más el riesgo sin pasar el atraso permitido.

Movimiento que usa: `mover_hora` (cambiar la hora de inicio de una tarea no fija). Separar
cuadrilla y máquina en el tiempo, adelantar lo expuesto al sol y reordenar tareas de una cuadrilla
son combinaciones de este mismo movimiento. `cambiar_zona` queda fuera: hoy el modelo no sabe qué
zonas admiten qué trabajo, y recomendarlo sería inventar.

Búsqueda (voraz más local):
1. Cribado: cada plan se simula con pocas jornadas (N_CRIBADO) y la misma semilla.
2. Ronda 1: todos los cambios de una tarea. Luego se combinan los mejores de dos en dos.
3. Rondas siguientes: sobre el mejor plan que cumple el atraso, se prueban de nuevo todos los
   cambios de una tarea; se detiene cuando ya no mejora o llega al tope de candidatos.
4. Los planes finalistas (frente de Pareto y los de menor riesgo) se vuelven a simular con las
   n_sim jornadas pedidas, y se marcan los no dominados (riesgo contra atraso).

Restricciones: el riesgo solo se mide de 08:00 a 18:00, así que ningún plan puede dejar más
trabajo después del fin de la jornada que el plan base (si no, "bajaría el riesgo" escondiendo
trabajo fuera de la ventana); tareas fijas no se mueven; una tarea no parte antes de que llegue su cuadrilla, ni
antes de que terminen (según su duración probable) las tareas de que depende, ni fuera de la
ventana de su máquina; nadie parte en la colación. Una cuadrilla y una máquina hacen una tarea a
la vez (lo resuelve el simulador).

Atraso: hora de término P50 del plan menos la del plan base, con las mismas jornadas sorteadas
(no menor que 0). También se informa en P90. Decide el jefe de obra; el motor solo propone.

La respuesta tiene la forma de docs/ejemplos/optimizar_respuesta.json, más campos opcionales
(ver docs/contrato.md).
"""
import math
import time

import numpy as np

from .modelos import OptimizarPeticion
from .simulador import _h, _hhmm, _media_ic, calcular

N_CRIBADO = 500          # jornadas por candidato durante la búsqueda
MAX_CANDIDATOS = 150     # tope de planes simulados en la búsqueda
MAX_PROFUNDIDAD = 4      # cambios encadenados como máximo
MEJORA_MIN = 0.005       # una ronda sigue solo si baja el riesgo al menos 0,5 % relativo
TOP_PARES = 6            # cuántos cambios sueltos se combinan de a dos
MAX_ESCENARIOS = 6       # escenarios devueltos además del plan base
TIEMPO_MAX_S = 30.0      # corte de seguridad de la búsqueda


class _Eval:
    """Resultado de simular un plan: riesgo por jornada y término por jornada."""

    def __init__(self, p_dia, termino, fuera):
        self.p_dia = p_dia
        self.termino = termino
        self.fuera = fuera  # persona-horas promedio de trabajo que queda después del fin de la jornada
        self.riesgo = float(p_dia.mean())
        self.p50 = float(np.percentile(termino, 50))
        self.p90 = float(np.percentile(termino, 90))


def _evaluar(plan, estado, observado, clima, n, semilla):
    tareas = [t.model_copy(update={"inicio_plan": estado.get(t.id, t.inicio_plan)}) for t in plan.tareas]
    r = calcular(plan.model_copy(update={"tareas": tareas}), observado, clima, n, semilla, con_aportes=False)
    personas = {c.id: c.personas for c in plan.cuadrillas}
    tam = np.array([personas[t.cuadrilla] for t in plan.tareas], float)
    exceso = np.maximum(r["fin"] - _h(plan.obra.jornada.fin), 0)
    return _Eval(1 - np.exp(-r["tot"].sum((1, 2))), r["fin"].max(1), float((exceso * tam).sum(1).mean()))


def _movimientos(plan, estado):
    """Cambios de hora permitidos desde un estado: (tarea, 'HH:00'). Ver restricciones arriba."""
    jor = plan.obra.jornada
    col_ini, col_fin = (_h(x) for x in jor.colacion)
    horas = [h for h in range(math.ceil(_h(jor.inicio)), math.floor(_h(jor.fin))) if not col_ini <= h < col_fin]
    por_id = {t.id: t for t in plan.tareas}
    cuad = {c.id: c for c in plan.cuadrillas}
    maq = {m.id: m for m in plan.maquinas}
    for t in plan.tareas:
        if t.fija:
            continue
        actual = _h(estado.get(t.id, t.inicio_plan))
        minimo = _h(cuad[t.cuadrilla].hora_llegada)
        for d in t.depende_de:
            minimo = max(minimo, _h(estado.get(d, por_id[d].inicio_plan)) + por_id[d].dur_probable_h)
        tope = math.inf
        if t.maquina:
            minimo = max(minimo, _h(maq[t.maquina].desde))
            tope = _h(maq[t.maquina].hasta) - t.dur_probable_h
        for h in horas:
            if h != actual and minimo - 1e-9 <= h <= tope + 1e-9:
                yield t.id, f"{h:02d}:00"


def _con_cambio(plan, estado, tarea, hora):
    """Estado nuevo (tupla ordenada de cambios respecto del plan). Volver a la hora original lo quita."""
    nuevo = dict(estado)
    original = next(t.inicio_plan for t in plan.tareas if t.id == tarea)
    if hora == original:
        nuevo.pop(tarea, None)
    else:
        nuevo[tarea] = hora
    return tuple(sorted(nuevo.items()))


def _domina(a, b):
    """a domina a b si no es peor en riesgo ni atraso y es mejor en alguno."""
    return a[0] <= b[0] and a[1] <= b[1] and (a[0] < b[0] or a[1] < b[1])


def _frente(puntos):
    """Índices de los puntos (riesgo, atraso) que ningún otro domina."""
    return [i for i, p in enumerate(puntos) if not any(_domina(q, p) for j, q in enumerate(puntos) if j != i)]


def _buscar(plan, observado, clima, atraso_max, semilla, n):
    """Devuelve (base, pool): pool = {estado: _Eval} con todos los planes simulados en el cribado."""
    base = _evaluar(plan, {}, observado, clima, n, semilla)
    pool = {(): base}
    vistos = {()}
    inicio = time.perf_counter()
    atraso = lambda e: max(0.0, e.p50 - base.p50)

    def probar(estado_padre, tarea, hora):
        clave = _con_cambio(plan, dict(estado_padre), tarea, hora)
        if clave in vistos or len(pool) >= MAX_CANDIDATOS or time.perf_counter() - inicio > TIEMPO_MAX_S:
            return None
        vistos.add(clave)
        ev = _evaluar(plan, dict(clave), observado, clima, n, semilla)
        padre = pool.get(estado_padre)
        if padre is not None and np.array_equal(ev.p_dia, padre.p_dia) and np.array_equal(ev.termino, padre.termino):
            return None  # el cambio no altera nada (p. ej. partir en la colación): no es un candidato
        if ev.fuera > base.fuera + 1e-6:
            return None  # sacar trabajo de la ventana medida bajaría el riesgo sin mejorar nada
        pool[clave] = ev
        return clave

    actual = ()
    for ronda in range(MAX_PROFUNDIDAD):
        nuevos = [probar(actual, t, h) for t, h in list(_movimientos(plan, dict(actual)))]
        nuevos = [k for k in nuevos if k]
        if ronda == 0:  # combinar de a dos los mejores cambios sueltos de tareas distintas
            mejores = sorted(nuevos, key=lambda k: pool[k].riesgo)[:TOP_PARES]
            for i, a in enumerate(mejores):
                for b in mejores[i + 1:]:
                    (ta, ha), (tb, hb) = a[0], b[0]
                    if ta != tb:
                        probar(a, tb, hb)
        factibles = [k for k, e in pool.items() if atraso(e) <= atraso_max]
        mejor = min(factibles, key=lambda k: pool[k].riesgo)
        if mejor == actual or pool[mejor].riesgo > pool[actual].riesgo * (1 - MEJORA_MIN):
            break
        actual = mejor
    return base, pool


def _nombre(plan, cambios):
    por_id = {t.id: t for t in plan.tareas}
    return "; ".join(f"{por_id[t].nombre} a las {a}" for t, a in cambios)


def optimizar(peticion: OptimizarPeticion) -> dict:
    plan, observado, clima = peticion.plan, peticion.observado, peticion.clima
    semilla = peticion.semilla if peticion.semilla is not None else int(np.random.SeedSequence().entropy % 2**31)
    n_cribado = min(N_CRIBADO, peticion.n_sim)

    base_c, pool = _buscar(plan, observado, clima, peticion.atraso_max_h, semilla, n_cribado)
    atraso_c = lambda e: max(0.0, e.p50 - base_c.p50)

    # Finalistas: frente de Pareto del cribado y los de menor riesgo; se re-simulan con n_sim
    claves = [k for k in pool if k]
    frente = {claves[i] for i in _frente([(pool[k].riesgo, atraso_c(pool[k])) for k in claves])}
    mejores = set(sorted(claves, key=lambda k: pool[k].riesgo)[:MAX_ESCENARIOS])
    finalistas = list(frente | mejores)

    base = _evaluar(plan, {}, observado, clima, peticion.n_sim, semilla)
    evals = {k: _evaluar(plan, dict(k), observado, clima, peticion.n_sim, semilla) for k in finalistas}
    atraso = lambda e: round(max(0.0, e.p50 - base.p50), 2)
    atraso90 = lambda e: round(max(0.0, e.p90 - base.p90), 2)

    # De los finalistas se muestran el frente y, hasta MAX_ESCENARIOS, los de menor riesgo
    orden = sorted(finalistas, key=lambda k: (evals[k].riesgo, atraso(evals[k])))
    puntos = [(base.riesgo, 0.0)] + [(evals[k].riesgo, atraso(evals[k])) for k in orden]
    en_frente = set(_frente(puntos))
    elegidos = [k for i, k in enumerate(orden, 1) if i in en_frente]
    elegidos += [k for k in orden if k not in elegidos][:max(0, MAX_ESCENARIOS - len(elegidos))]
    elegidos = sorted(elegidos[:MAX_ESCENARIOS], key=lambda k: (evals[k].riesgo, atraso(evals[k])))

    def escenario(i, clave, ev):
        m, lo, hi = _media_ic(ev.p_dia)
        cambios = [{"tipo": "mover_hora", "tarea": t, "de": next(x.inicio_plan for x in plan.tareas if x.id == t), "a": a}
                   for t, a in clave]
        return {"id": f"E-{i:02d}", "nombre": _nombre(plan, clave) if clave else "Plan base", "cambios": cambios,
                "riesgo": round(float(m), 6), "ic95": [round(float(lo), 6), round(float(hi), 6)],
                "reduccion_pct": round((base.riesgo - ev.riesgo) / base.riesgo * 100, 1) if base.riesgo else 0.0,
                "atraso_h": atraso(ev), "atraso_p90_h": atraso90(ev),
                "termino_p50": _hhmm(ev.p50), "termino_p90": _hhmm(ev.p90), "no_dominado": False}

    escenarios = [escenario(0, (), base)] + [escenario(i, k, evals[k]) for i, k in enumerate(elegidos, 1)]
    puntos = [(e["riesgo"], e["atraso_h"]) for e in escenarios]
    for i in _frente(puntos):
        escenarios[i]["no_dominado"] = True

    # Recomendado: menor riesgo con atraso bajo el límite y una baja real (comparando jornada a jornada)
    def baja_real(ev):
        d = base.p_dia - ev.p_dia
        return d.mean() - 1.96 * d.std(ddof=1) / math.sqrt(len(d)) > 0 if len(d) > 1 else d.mean() > 0

    aptos = [e for e, k in zip(escenarios[1:], elegidos)
             if e["atraso_h"] <= peticion.atraso_max_h + 1e-9 and baja_real(evals[k])]
    recomendado = min(aptos, key=lambda e: (e["riesgo"], e["atraso_h"]))["id"] if aptos else "E-00"

    return {"n_sim": peticion.n_sim, "semilla": semilla, "atraso_max_h": peticion.atraso_max_h,
            "es_ejemplo": False, "candidatos_evaluados": len(pool), "duracion_ms": None,
            "recomendado": recomendado, "escenarios": escenarios}
