"""Verificación del simulador real, punto por punto. Uso (en motor/):  python verificar.py

Cada línea dice qué se revisa, el resultado y si pasa. Pégalo en la bóveda (Metricas)
cuando cambies algo del motor.
"""
import json
import sys
import time
from pathlib import Path

import numpy as np

from app import factores as fx
from app import optimizador, simulador
from app.modelos import OptimizarPeticion, SimularPeticion

sys.stdout.reconfigure(encoding="utf-8")
EJ = Path(__file__).resolve().parents[1] / "docs" / "ejemplos"
datos = json.loads((EJ / "simular_peticion.json").read_text(encoding="utf-8"))
ok_total = True


def linea(ok, que, detalle):
    global ok_total
    ok_total &= ok
    print(f"[{'OK' if ok else 'FALLA'}] {que}: {detalle}")


def pedir(**cambios):
    return SimularPeticion.model_validate(datos | cambios)


def top(r, k=5):
    return [(c["zona"], c["hora"]) for c in sorted(r["celdas"], key=lambda c: -c["prob"])[:k]]


# 1. Velocidad
t0 = time.perf_counter()
r = simulador.simular(pedir(n_sim=5000))
ms = (time.perf_counter() - t0) * 1000
linea(ms < 2000, "Velocidad con 5.000 jornadas", f"{ms:.0f} ms (meta < 2.000)")

# 2. Reproducible
linea(simulador.simular(pedir(n_sim=1000)) == simulador.simular(pedir(n_sim=1000)),
      "Misma semilla, mismo resultado", "comparación completa")

# 3. Convergencia
anchos = [c["ancho_ic95"] for c in r["convergencia"]]
linea(anchos[-1] < anchos[0], "Convergencia", " -> ".join(f"n={c['n']}: {c['ancho_ic95']:.2e}" for c in r["convergencia"]))

# 4. Conflictos sembrados (sin observaciones): cada uno debe ser la peor hora de su zona
base = simulador.simular(pedir(n_sim=5000, observado=[]))
for nombre, zona, horas in [("izaje sobre moldaje", "Z-B", (10, 11)), ("losa a pleno sol", "Z-D", range(14, 18)),
                            ("descarga con peones", "Z-C", (10, 11))]:
    celdas = [c for c in base["celdas"] if c["zona"] == zona]
    peor = max(celdas, key=lambda c: c["prob"])
    linea(peor["hora"] in horas, f"Conflicto {nombre} ({zona})",
          f"peor hora {peor['hora']}:00, índice {peor['indice']}")

# 5. La cámara sube el riesgo
c = lambda res: next(x for x in res["celdas"] if (x["zona"], x["hora"]) == ("Z-B", 11))
linea(c(r)["prob"] > c(base)["prob"], "Observación (silla, escalera, sin casco) en Z-B 11",
      f"índice {c(base)['indice']} -> {c(r)['indice']}")

# 5b. Una observación nunca baja el riesgo de su celda (la cámara ve solo una parte de la zona)
pocas = simulador.simular(pedir(n_sim=2000, observado=[{"zona": "Z-B", "hora": 11, "personas": 2, "peligros": ["escalera"]}]))
base2 = simulador.simular(pedir(n_sim=2000, observado=[]))
linea(c(pocas)["prob"] >= c(base2)["prob"], "Ver menos gente que la planificada no baja el riesgo",
      f"Z-B 11 con 2 personas y escalera: índice {c(base2)['indice']} -> {c(pocas)['indice']}")

# 6. Sensibilidad: cada factor +-50% de su efecto; ¿cambia el top 5?
ref = set(top(base))
peores = []
pp = pedir(observado=[])
for f in list(fx.F) + list(fx.PENDIENTE):
    for escala in (0.5, 1.5):
        F2, P2 = dict(fx.F), dict(fx.PENDIENTE)
        if f in F2:
            F2[f] = 1 + (fx.F[f] - 1) * escala
        else:
            P2[f] = fx.PENDIENTE[f] * escala
        rr = simulador.respuesta(simulador.calcular(pp.plan, [], pp.clima, 2000, 42, F=F2, pendiente=P2), 2000, 42)
        comunes = len(ref & set(top(rr)))
        peores.append((comunes, f, escala))
minimo = min(peores)
linea(minimo[0] >= 3, "Sensibilidad (factores +-50%)",
      f"en el peor caso ({minimo[1]} x{minimo[2]}) se mantienen {minimo[0]} de las 5 peores celdas")

# 7. Optimizador: velocidad, reproducible, respeta restricciones y supera al azar
opt = json.loads((EJ / "optimizar_peticion.json").read_text(encoding="utf-8"))
pedir_opt = lambda **c: OptimizarPeticion.model_validate(opt | c)
t0 = time.perf_counter()
ro = optimizador.optimizar(pedir_opt(n_sim=2000, semilla=42, atraso_max_h=0.5))
seg = time.perf_counter() - t0
linea(seg < 10, "Optimizador con 2.000 jornadas", f"{seg:.1f} s y {ro['candidatos_evaluados']} planes probados (meta < 10 s)")
linea(optimizador.optimizar(pedir_opt(n_sim=500, semilla=3)) == optimizador.optimizar(pedir_opt(n_sim=500, semilla=3)),
      "Optimizador: misma semilla, mismo resultado", "comparación completa")
base_o = ro["escenarios"][0]
rec = next(e for e in ro["escenarios"] if e["id"] == ro["recomendado"])
linea(rec["atraso_h"] <= 0.5 and rec["riesgo"] <= base_o["riesgo"], "Recomendado cumple el atraso y no sube el riesgo",
      f"{rec['id']}: riesgo {rec['riesgo']} (base {base_o['riesgo']}, {rec['reduccion_pct']} %), atraso {rec['atraso_h']} h")
p_o = pedir_opt(n_sim=500, semilla=7, atraso_max_h=0.5)
ro7 = optimizador.optimizar(p_o)
ev0 = optimizador._evaluar(p_o.plan, {}, p_o.observado, p_o.clima, 500, 7)
fuera = max(optimizador._evaluar(p_o.plan, {c["tarea"]: c["a"] for c in e["cambios"]}, p_o.observado, p_o.clima, 500, 7).fuera
            for e in ro7["escenarios"])
linea(fuera <= ev0.fuera + 1e-6, "Ningún plan esconde trabajo después de las 18:00",
      f"persona-horas fuera de la ventana: base {ev0.fuera:.2f}, máximo en escenarios {fuera:.2f}")
rng = np.random.default_rng(0)
azar = []
for _ in range(200):
    estado = {}
    for _ in range(rng.integers(1, 5)):
        movs = list(optimizador._movimientos(p_o.plan, estado))
        t, h = movs[rng.integers(len(movs))]
        estado = dict(optimizador._con_cambio(p_o.plan, estado, t, h))
    ev = optimizador._evaluar(p_o.plan, estado, p_o.observado, p_o.clima, 500, 7)
    if ev.p50 - ev0.p50 <= 0.5 and ev.fuera <= ev0.fuera + 1e-6:
        azar.append(ev.riesgo)
mejor_o = min(e["riesgo"] for e in ro7["escenarios"] if e["atraso_h"] <= 0.5)
linea(bool(azar) and mejor_o <= min(azar) * 1.001, "Optimizador supera a 200 planes al azar",
      f"mejor encontrado {mejor_o:.6f} contra mejor al azar {min(azar):.6f}")

# 8. Fuentes de cada parámetro
tipos = {}
for nombre, (tipo, _) in fx.FUENTES.items():
    tipos.setdefault(tipo, []).append(nombre)
print("\nFuentes:", "; ".join(f"{t}: {', '.join(n)}" for t, n in sorted(tipos.items())))

# Resumen para la bóveda
print("\nPeores celdas con observación:", [(z, h, x["indice"]) for (z, h), x in
      zip(top(r), sorted(r["celdas"], key=lambda c: -c["prob"])[:5])])
print("Riesgo de la jornada:", r["riesgo_jornada"], "| término", r["termino"])
print("Recomendado por el optimizador:", rec["id"], "|", rec["nombre"])
print("\nRESULTADO:", "todo OK" if ok_total else "hay fallas")
sys.exit(0 if ok_total else 1)
