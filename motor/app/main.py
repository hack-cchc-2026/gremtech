"""API del motor de riesgo.

MOTOR_MODO=ejemplo (por defecto): valida la petición contra el contrato y devuelve
las respuestas de docs/ejemplos/. MOTOR_MODO=real: usa simulador.py. La forma de la
respuesta es la misma en los dos modos.
"""
import json
import os
import time
from pathlib import Path

from fastapi import FastAPI

from . import fuentes, optimizador, simulador
from .modelos import OptimizarPeticion, SimularPeticion

VERSION = "0.1.1"
MODO = os.getenv("MOTOR_MODO", "ejemplo")
EJEMPLOS = Path(os.getenv("EJEMPLOS_DIR", Path(__file__).resolve().parents[2] / "docs" / "ejemplos"))

app = FastAPI(title="Motor de riesgo Gremtech", version=VERSION)
_ultima_ms: float | None = None


def _ejemplo(nombre: str) -> dict:
    return json.loads((EJEMPLOS / nombre).read_text(encoding="utf-8"))


@app.get("/salud")
def salud() -> dict:
    return {"estado": "ok", "modo": MODO, "version": VERSION, "ultima_simulacion_ms": _ultima_ms}


@app.get("/fuentes")
def obtener_fuentes() -> dict:
    """De dónde sale cada parámetro del modelo, con citas listas para el agente. Igual en los dos modos."""
    return fuentes.catalogo()


@app.post("/simular")
def simular(peticion: SimularPeticion) -> dict:
    global _ultima_ms
    t0 = time.perf_counter()
    if MODO == "real":
        respuesta = simulador.simular(peticion)
    else:
        respuesta = _ejemplo("simular_respuesta.json")
        respuesta.update(n_sim=peticion.n_sim, semilla=peticion.semilla)
    _ultima_ms = round((time.perf_counter() - t0) * 1000, 1)
    respuesta["duracion_ms"] = _ultima_ms
    return respuesta


@app.post("/optimizar")
def optimizar(peticion: OptimizarPeticion) -> dict:
    global _ultima_ms
    t0 = time.perf_counter()
    if MODO == "real":
        respuesta = optimizador.optimizar(peticion)
    else:
        respuesta = _ejemplo("optimizar_respuesta.json")
        respuesta.update(n_sim=peticion.n_sim, semilla=peticion.semilla, atraso_max_h=peticion.atraso_max_h)
    respuesta["duracion_ms"] = round((time.perf_counter() - t0) * 1000, 1)
    return respuesta
