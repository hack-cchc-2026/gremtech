"""Verificación del simulador real, punto por punto. Uso (en motor/):  python verificar.py

Cada línea dice qué se revisa, el resultado y si pasa. Pégalo en la bóveda (Metricas)
cuando cambies algo del motor.
"""
import json
import sys
import time
from pathlib import Path

from app import factores as fx
from app import simulador
from app.modelos import SimularPeticion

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

# 4. Conflictos sembrados (sin observaciones)
base = simulador.simular(pedir(n_sim=5000, observado=[]))
t10 = top(base, 10)
for nombre, celdas in [("izaje sobre moldaje (Z-B 10-11)", {("Z-B", 10), ("Z-B", 11)}),
                       ("losa a pleno sol (Z-D 14-17)", {("Z-D", h) for h in range(14, 18)}),
                       ("descarga con peones (Z-C 10-11)", {("Z-C", 10), ("Z-C", 11)})]:
    linea(bool(set(t10) & celdas), f"Conflicto {nombre}", "en el top 10" if set(t10) & celdas else f"no aparece: {t10}")

# 5. La cámara sube el riesgo
c = lambda res: next(x for x in res["celdas"] if (x["zona"], x["hora"]) == ("Z-B", 11))
linea(c(r)["prob"] > c(base)["prob"], "Observación (silla, escalera, sin casco) en Z-B 11",
      f"índice {c(base)['indice']} -> {c(r)['indice']}")

# 6. Sensibilidad: cada factor +-50% de su efecto; ¿cambia el top 5?
ref = set(top(base))
peores = []
for f in fx.F:
    for escala in (0.5, 1.5):
        F2 = dict(fx.F)
        F2[f] = 1 + (fx.F[f] - 1) * escala
        rr = simulador.respuesta(simulador.calcular(*(lambda p: (p.plan, p.observado, p.clima, 2000, 42))(pedir()), F=F2), 2000, 42)
        comunes = len(ref & set(top(rr)))
        peores.append((comunes, f, escala))
minimo = min(peores)
linea(minimo[0] >= 3, "Sensibilidad (factores +-50%)",
      f"en el peor caso ({minimo[1]} x{minimo[2]}) se mantienen {minimo[0]} de las 5 peores celdas")

# Resumen para la bóveda
print("\nPeores celdas con observación:", [(z, h, x["indice"]) for (z, h), x in
      zip(top(r), sorted(r["celdas"], key=lambda c: -c["prob"])[:5])])
print("Riesgo de la jornada:", r["riesgo_jornada"], "| término", r["termino"])
print("\nRESULTADO:", "todo OK" if ok_total else "hay fallas")
sys.exit(0 if ok_total else 1)
