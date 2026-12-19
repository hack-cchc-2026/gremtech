"""Simulador Monte Carlo del riesgo de la jornada (MOTOR_MODO=real).

Idea en una frase: sortear miles de jornadas posibles (las tareas no duran lo
planificado) y, en cada una, calcular la probabilidad de caída y de golpe por zona y hora.

Pasos de cada jornada simulada (todo vectorizado: las n jornadas van juntas en NumPy):
1. Duración de cada tarea: triangular(dur_min_h, dur_probable_h, dur_max_h).
2. Calendario: una tarea parte en su hora del plan o cuando terminan sus dependencias y su
   cuadrilla queda libre (lo que pase último). Las tareas fijas no se mueven. La colación
   pausa el trabajo.
3. Por celda (zona, hora): personas expuestas = tamaño de cuadrilla x fracción de la hora
   trabajada; factores activos (factores.py). Lo observado por la cámara se suma al plan: personas =
   máximo entre plan y lo visto (la cámara ve solo una parte de la zona) y los peligros vistos se
   activan; una observación nunca baja el riesgo de su celda.
4. lambda_k = personas x LAMBDA0_k x producto de factores; P = 1 - exp(-suma lambda).

En vez de sortear si hubo un accidente (Poisson), se promedia P entre jornadas: da el mismo
valor esperado con mucha menos varianza.

La respuesta tiene exactamente la forma de docs/ejemplos/simular_respuesta.json.
"""
import math

import numpy as np

from . import factores as fx
from .modelos import SimularPeticion

HORAS = np.array(fx.HORAS, dtype=float)
FACTORES = list(fx.F) + list(fx.PENDIENTE)


def _h(texto: str) -> float:
    hh, mm = texto.split(":")
    return int(hh) + int(mm) / 60


def _hhmm(x: float) -> str:
    minutos = int(round(x * 60 / 5) * 5)  # redondeo a 5 minutos
    return f"{minutos // 60:02d}:{minutos % 60:02d}"


def _triangular(rng, a, m, b, n):
    """Inversa de la acumulada triangular; acepta a == b (duración fija)."""
    u = rng.random(n)
    if b <= a:
        return np.full(n, a)
    c = (m - a) / (b - a)
    return np.where(u < c, a + np.sqrt(u * (b - a) * (m - a)), b - np.sqrt((1 - u) * (b - a) * (b - m)))


def _orden_topologico(tareas):
    por_id = {t.id: t for t in tareas}
    hecho, orden = set(), []

    def visitar(t, camino=()):
        if t.id in hecho:
            return
        if t.id in camino:
            raise ValueError(f"Dependencia circular en {t.id}")
        for d in t.depende_de:
            visitar(por_id[d], camino + (t.id,))
        hecho.add(t.id)
        orden.append(t)

    for t in sorted(tareas, key=lambda t: _h(t.inicio_plan)):
        visitar(t)
    return orden


def calendario(plan, n, rng):
    """Inicio y fin de cada tarea en cada jornada: arrays (n, T) en horas decimales."""
    col_ini, col_fin = (_h(x) for x in plan.obra.jornada.colacion)
    tareas = _orden_topologico(plan.tareas)
    idx = {t.id: i for i, t in enumerate(plan.tareas)}
    ini = np.zeros((n, len(plan.tareas)))
    fin = np.zeros_like(ini)
    # Duraciones sorteadas en el orden del plan, no del calendario: así mover una tarea de hora no
    # cambia el azar de las demás, y dos escenarios con la misma semilla se comparan jornada a jornada.
    duraciones = [_triangular(rng, t.dur_min_h, t.dur_probable_h, t.dur_max_h, n) for t in plan.tareas]
    libre = {}  # cuadrilla -> hora en que queda libre
    libre_maq = {}  # máquina -> hora en que queda libre (una máquina hace una tarea a la vez)
    for t in tareas:
        i = idx[t.id]
        dur = duraciones[i]
        s = np.full(n, _h(t.inicio_plan))
        if not t.fija:
            for d in t.depende_de:
                s = np.maximum(s, fin[:, idx[d]])
            s = np.maximum(s, libre.get(t.cuadrilla, s))
            if t.maquina:
                s = np.maximum(s, libre_maq.get(t.maquina, s))
        s = np.where((s >= col_ini) & (s < col_fin), col_fin, s)            # no parte en colación
        e = s + dur
        e = np.where((s < col_ini) & (e > col_ini), e + (col_fin - col_ini), e)  # la colación pausa
        ini[:, i], fin[:, i] = s, e
        libre[t.cuadrilla] = e
        if t.maquina:
            libre_maq[t.maquina] = e
    return ini, fin


def _fraccion_por_hora(ini, fin, colacion):
    """Fracción de cada bloque horario trabajada por cada tarea: (n, T, H)."""
    h0 = HORAS[None, None, :]
    f = np.clip(np.minimum(fin[..., None], h0 + 1) - np.maximum(ini[..., None], h0), 0, 1)
    f[..., HORAS == math.floor(colacion)] = 0
    return f


def calcular(plan, observado, clima, n_sim, semilla, F=None, pendiente=None, con_aportes=True):
    """Núcleo del simulador. F y pendiente permiten cambiar factores (sensibilidad).
    con_aportes=False omite el desglose por factor (más rápido; lo usa el optimizador)."""
    F = F or fx.F
    pend = pendiente or fx.PENDIENTE
    rng = np.random.default_rng(semilla)
    zonas = [z.id for z in plan.zonas]
    Z, H, T = len(zonas), len(HORAS), len(plan.tareas)
    cuad = {c.id: c for c in plan.cuadrillas}
    cuad_ids = list(cuad)
    colacion = _h(plan.obra.jornada.colacion[0])

    ini, fin = calendario(plan, n_sim, rng)
    frac = _fraccion_por_hora(ini, fin, colacion)                          # (n, T, H)
    activa = frac > 0

    en_zona = np.zeros((T, Z))
    en_cuad = np.zeros((T, len(cuad_ids)))
    for i, t in enumerate(plan.tareas):
        en_zona[i, zonas.index(t.zona)] = 1
        en_cuad[i, cuad_ids.index(t.cuadrilla)] = 1
    tam = np.array([cuad[t.cuadrilla].personas for t in plan.tareas], float)
    vec = lambda attr: np.array([bool(getattr(t, attr)) for t in plan.tareas], float)

    personas = np.einsum("tz,t,nth->nzh", en_zona, tam, frac)
    hay = lambda pesos: np.einsum("tz,t,nth->nzh", en_zona, pesos, activa.astype(float)) > 0
    cuadrillas_activas = (np.einsum("tz,tc,nth->nzhc", en_zona, en_cuad, activa.astype(float)) > 0).sum(-1)

    flags = {f: np.zeros((n_sim, Z, H), bool) for f in fx.F}
    flags["altura"] |= hay(vec("altura"))
    flags["maquina_carga"] |= hay(np.array([t.maquina is not None for t in plan.tareas], float)) & (cuadrillas_activas > 1)

    # Clima por celda: pronóstico de la petición (o perfil) y, si hay, lo observado
    clima_h = dict(fx.PERFIL_CLIMA)
    clima_h.update({c.hora: (c.temperatura_c, c.humedad) for c in clima})
    temp = np.array([[clima_h[h][0] for h in fx.HORAS] for _ in plan.zonas], float)   # (Z, H)
    exterior = np.array([z.exterior for z in plan.zonas])[:, None]
    al_sol = hay(vec("sol")) & exterior[None]

    capacidad = np.array([z.capacidad_personas for z in plan.zonas], float)[None, :, None]
    for o in observado:  # lo que vio la cámara se suma al plan en esa celda
        if o.zona not in zonas:
            continue
        zi, hi = zonas.index(o.zona), fx.HORAS.index(o.hora)
        # La cámara ve solo una parte de la zona: ver menos gente que la planificada no la saca de ahí
        personas[:, zi, hi] = np.maximum(personas[:, zi, hi], o.personas)
        for p in o.peligros:
            flags[fx.PELIGRO_A_FACTOR[p]][:, zi, hi] = True
        flags["cercania"][:, zi, hi] |= o.cerca_de_peligro > 0
        flags["no_identificada"][:, zi, hi] |= o.no_identificadas > 0
        flags["sin_epp"][:, zi, hi] |= (o.sin_casco + o.sin_chaleco) > 0
        if o.temperatura_c is not None and plan.zonas[zi].exterior:
            temp[zi, hi] = o.temperatura_c
            al_sol[:, zi, hi] = True
    flags["hacinamiento"] |= personas > capacidad

    # Efecto de cada factor como log del multiplicador, por celda y jornada
    hay_gente = personas > 0
    efecto = {f: flags[f] * math.log(F[f]) * hay_gente for f in fx.F}
    log_calor = np.log([[fx.multiplicador_calor(t, pend["calor"]) for t in fila] for fila in temp])
    efecto["calor"] = al_sol * log_calor[None] * hay_gente
    inicio = _h(plan.obra.jornada.inicio)
    trabajadas = np.cumsum([(h >= inicio) and (h != math.floor(colacion)) for h in fx.HORAS])
    log_fatiga = np.log([fx.multiplicador_fatiga(int(n), pend["fatiga"]) for n in trabajadas])
    efecto["fatiga"] = np.broadcast_to(log_fatiga, personas.shape) * hay_gente

    lam = {}
    for k in ("caida", "golpe"):
        log_mult = sum(efecto[f] for f in FACTORES if k in fx.AFECTA[f])
        lam[k] = personas * fx.LAMBDA0[k] * np.exp(log_mult)
    tot = lam["caida"] + lam["golpe"]
    base = personas * (fx.LAMBDA0["caida"] + fx.LAMBDA0["golpe"])

    if not con_aportes:
        return {"personas": personas, "lam": lam, "tot": tot, "aportes": {}, "fin": fin,
                "zonas": zonas, "n": n_sim}

    # Aportes: el exceso sobre la base se reparte según el log del multiplicador de cada
    # factor activo, y se promedia entre jornadas ponderando por lambda.
    suma_log = sum(efecto[f] for f in FACTORES)
    exceso = np.where(tot > 0, (tot - base) / np.where(tot > 0, tot, 1), 0)
    peso = tot.sum(0)
    aportes = {}
    for f in FACTORES:
        cuota = np.where(suma_log > 0, exceso * efecto[f] / np.where(suma_log > 0, suma_log, 1), 0)
        aportes[f] = np.where(peso > 0, (tot * cuota).sum(0) / np.where(peso > 0, peso, 1), 0)

    return {"personas": personas, "lam": lam, "tot": tot, "aportes": aportes, "fin": fin,
            "zonas": zonas, "n": n_sim}


def _media_ic(x, eje=0):
    m = x.mean(eje)
    s = x.std(eje, ddof=1) if x.shape[eje] > 1 else np.zeros_like(m)
    d = 1.96 * s / math.sqrt(x.shape[eje])
    return m, np.maximum(m - d, 0), m + d


def respuesta(r, n_sim, semilla, escenario_id="E-00") -> dict:
    p = 1 - np.exp(-r["tot"])
    pm, pl, pu = _media_ic(p)
    pc = (1 - np.exp(-r["lam"]["caida"])).mean(0)
    pg = (1 - np.exp(-r["lam"]["golpe"])).mean(0)
    tipico = 5 * (fx.LAMBDA0["caida"] + fx.LAMBDA0["golpe"])
    indice = r["tot"].mean(0) / tipico
    pers = r["personas"].mean(0)

    celdas = []
    for zi, z in enumerate(r["zonas"]):
        for hi, h in enumerate(fx.HORAS):
            aportes = {f: round(float(v[zi, hi]), 3) for f, v in sorted(r["aportes"].items()) if v[zi, hi] >= 0.0005}
            celdas.append({"zona": z, "hora": h, "personas": int(round(pers[zi, hi])),
                           "prob": round(float(pm[zi, hi]), 6),
                           "ic95": [round(float(pl[zi, hi]), 6), round(float(pu[zi, hi]), 6)],
                           "prob_caida": round(float(pc[zi, hi]), 6), "prob_golpe": round(float(pg[zi, hi]), 6),
                           "indice": round(float(indice[zi, hi]), 2), "aportes": aportes})

    lam_dia = r["tot"].sum((1, 2))
    p_dia = 1 - np.exp(-lam_dia)
    jm, jl, ju = _media_ic(p_dia)
    termino = r["fin"].max(1)
    pasos = [k for k in (250, 500, 1000, 2000, 5000, 10000, 20000, 50000) if k < n_sim] + [n_sim]
    convergencia = [{"n": k, "ancho_ic95": round(float(2 * 1.96 * p_dia[:k].std(ddof=1) / math.sqrt(k)), 8)}
                    for k in pasos if k > 1]
    return {
        "escenario_id": escenario_id, "n_sim": n_sim, "semilla": semilla, "duracion_ms": None,
        "es_ejemplo": False,
        "riesgo_jornada": {"prob": round(float(jm), 6), "ic95": [round(float(jl), 6), round(float(ju), 6)],
                           "incidentes_cada_1000": round(float(lam_dia.mean() * 1000), 2)},
        "celdas": celdas,
        "termino": {"p50": _hhmm(float(np.percentile(termino, 50))), "p90": _hhmm(float(np.percentile(termino, 90)))},
        "convergencia": convergencia,
    }


def simular(peticion: SimularPeticion) -> dict:
    r = calcular(peticion.plan, peticion.observado, peticion.clima, peticion.n_sim, peticion.semilla)
    return respuesta(r, peticion.n_sim, peticion.semilla)
