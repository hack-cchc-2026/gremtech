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
    from app.factores import LAMBDA0
    lam = 5 * LAMBDA0["caida"] * 3 + 5 * LAMBDA0["golpe"]  # caída x3 por altura + golpe sin factores
    c8 = next(c for c in r["celdas"] if c["hora"] == 8)
    c10 = next(c for c in r["celdas"] if c["hora"] == 10)
    assert math.isclose(c8["prob"], 1 - math.exp(-lam), abs_tol=1e-6)
    assert c10["prob"] == 0
    assert math.isclose(r["riesgo_jornada"]["prob"], 1 - math.exp(-2 * lam), abs_tol=1e-6)
    base = 5 * (LAMBDA0["caida"] + LAMBDA0["golpe"])
    assert c8["aportes"] == {"altura": round((lam - base) / lam, 3)}
    assert r["termino"]["p50"] == "10:00"


def test_reproducible_con_semilla():
    p = SimularPeticion.model_validate(cargar("simular_peticion.json") | {"n_sim": 500})
    assert simulador.simular(p) == simulador.simular(p)


def test_forma_igual_al_ejemplo():
    p = SimularPeticion.model_validate(cargar("simular_peticion.json") | {"n_sim": 500})
    ejemplo = {k for k in claves(cargar("simular_respuesta.json")) if not k.startswith("celdas.aportes.")}
    assert ejemplo <= claves(simulador.simular(p))


def peor_hora(r, zona):
    return max((c for c in r["celdas"] if c["zona"] == zona), key=lambda c: c["prob"])["hora"]


def test_encuentra_los_tres_conflictos():
    """Cada conflicto sembrado es la peor hora de su zona."""
    datos = cargar("simular_peticion.json") | {"n_sim": 1000, "observado": []}
    r = simulador.simular(SimularPeticion.model_validate(datos))
    assert peor_hora(r, "Z-B") in (10, 11)          # izaje sobre moldaje
    assert peor_hora(r, "Z-D") in range(14, 18)     # losa a pleno sol
    assert peor_hora(r, "Z-C") in (10, 11)          # descarga con peones


def test_observacion_sube_el_riesgo():
    datos = cargar("simular_peticion.json") | {"n_sim": 500}
    con = simulador.simular(SimularPeticion.model_validate(datos))
    sin = simulador.simular(SimularPeticion.model_validate(datos | {"observado": []}))
    celda = lambda r: next(c for c in r["celdas"] if (c["zona"], c["hora"]) == ("Z-B", 11))
    assert celda(con)["prob"] > celda(sin)["prob"]


def test_observacion_nunca_baja_el_riesgo():
    """La cámara ve solo una parte de la zona: ver menos gente que la planificada no baja el riesgo."""
    datos = cargar("simular_peticion.json") | {"n_sim": 500, "semilla": 3}
    sin = simulador.simular(SimularPeticion.model_validate(datos | {"observado": []}))
    por_celda = {(c["zona"], c["hora"]): c["prob"] for c in sin["celdas"]}
    casos = [{"zona": z, "hora": h, "personas": n, "peligros": p}
             for z in ("Z-A", "Z-B", "Z-C", "Z-D") for h in (9, 11, 15) for n in (0, 2) for p in ([], ["silla"])]
    for o in casos:
        con = simulador.simular(SimularPeticion.model_validate(datos | {"observado": [o]}))
        celda = next(c for c in con["celdas"] if (c["zona"], c["hora"]) == (o["zona"], o["hora"]))
        assert celda["prob"] >= por_celda[(o["zona"], o["hora"])] - 1e-12, o


def test_ver_silla_con_gente_cerca_sube_el_riesgo():
    """El caso de Integración 1: la cámara ve una silla con alguien cerca y el riesgo de la celda sube."""
    datos = cargar("simular_peticion.json") | {"n_sim": 500, "semilla": 3}
    sin = simulador.simular(SimularPeticion.model_validate(datos | {"observado": []}))
    for zona, hora in [("Z-B", 11), ("Z-C", 15), ("Z-C", 10)]:
        o = {"zona": zona, "hora": hora, "personas": 2, "peligros": ["silla"], "cerca_de_peligro": 1}
        con = simulador.simular(SimularPeticion.model_validate(datos | {"observado": [o]}))
        celda = lambda r: next(c for c in r["celdas"] if (c["zona"], c["hora"]) == (zona, hora))
        assert celda(con)["indice"] > celda(sin)["indice"], (zona, hora)
