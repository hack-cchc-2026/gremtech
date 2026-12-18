"""Pruebas del simulador real: caso a mano, reproducibilidad, forma y conflictos."""
import copy
import json
import math

from app import simulador
from app.main import EJEMPLOS
from app.modelos import SimularPeticion

from .test_contrato import claves


def cargar(nombre):
    return json.loads((EJEMPLOS / nombre).read_text(encoding="utf-8"))


def caso_a_mano():
    """1 zona interior, 1 cuadrilla de 5, 1 tarea en altura de 08:00 a 10:00 sin incertidumbre."""
    return SimularPeticion.model_validate({
        "plan": {
            "obra": {"id": "O", "nombre": "a mano", "fecha": "2026-12-19"},
            "zonas": [{"id": "Z-A", "nombre": "A", "exterior": False, "capacidad_personas": 8}],
            "cuadrillas": [{"id": "C-1", "nombre": "c", "personas": 5, "especialidad": "x", "hora_llegada": "08:00"}],
            "tareas": [{"id": "T-1", "nombre": "t", "zona": "Z-A", "cuadrilla": "C-1", "inicio_plan": "08:00",
                        "dur_min_h": 2, "dur_probable_h": 2, "dur_max_h": 2, "altura": True, "sol": False}]},
        "n_sim": 200, "semilla": 1})


def test_caso_a_mano():
    r = simulador.simular(caso_a_mano())
    lam = 5 * 6e-6 * 3 + 5 * 8e-6          # caída x3 por altura + golpe sin factores
    c8 = next(c for c in r["celdas"] if c["hora"] == 8)
    c10 = next(c for c in r["celdas"] if c["hora"] == 10)
    assert math.isclose(c8["prob"], 1 - math.exp(-lam), rel_tol=1e-3)
    assert c10["prob"] == 0
    assert math.isclose(r["riesgo_jornada"]["prob"], 1 - math.exp(-2 * lam), rel_tol=1e-3)
    assert c8["aportes"] == {"altura": round((lam - 5 * 14e-6) / lam, 3)}
    assert r["termino"]["p50"] == "10:00"


def test_reproducible_con_semilla():
    p = SimularPeticion.model_validate(cargar("simular_peticion.json") | {"n_sim": 500})
    assert simulador.simular(p) == simulador.simular(p)


def test_forma_igual_al_ejemplo():
    p = SimularPeticion.model_validate(cargar("simular_peticion.json") | {"n_sim": 500})
    ejemplo = {k for k in claves(cargar("simular_respuesta.json")) if not k.startswith("celdas.aportes.")}
    assert ejemplo <= claves(simulador.simular(p))


def test_encuentra_los_tres_conflictos():
    datos = cargar("simular_peticion.json") | {"n_sim": 1000, "observado": []}
    r = simulador.simular(SimularPeticion.model_validate(datos))
    top = {(c["zona"], c["hora"]) for c in sorted(r["celdas"], key=lambda c: -c["prob"])[:10]}
    assert top & {("Z-B", 10), ("Z-B", 11)}, top     # izaje sobre moldaje
    assert top & {("Z-D", h) for h in range(14, 18)}, top  # losa a pleno sol
    assert ("Z-C", 10) in top or ("Z-C", 11) in top, top   # descarga con peones


def test_observacion_sube_el_riesgo():
    datos = cargar("simular_peticion.json") | {"n_sim": 500}
    con = simulador.simular(SimularPeticion.model_validate(datos))
    sin = simulador.simular(SimularPeticion.model_validate(datos | {"observado": []}))
    celda = lambda r: next(c for c in r["celdas"] if (c["zona"], c["hora"]) == ("Z-B", 11))
    assert celda(con)["prob"] > celda(sin)["prob"]
