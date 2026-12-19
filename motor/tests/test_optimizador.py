"""Pruebas del optimizador: caso a mano, restricciones, reproducibilidad y forma de la respuesta."""
import json

import numpy as np
import pytest

from app import main, optimizador
from app.main import EJEMPLOS
from app.modelos import OptimizarPeticion

from .test_contrato import claves, cliente


def cargar(nombre):
    return json.loads((EJEMPLOS / nombre).read_text(encoding="utf-8"))


def peticion_ejemplo(**cambios):
    return OptimizarPeticion.model_validate(cargar("optimizar_peticion.json") | {"n_sim": 500, "semilla": 7} | cambios)


def caso_a_mano(atraso_max_h):
    """Una zona, dos cuadrillas a la vez de 08:00 a 10:00 (una en altura, otra con máquina de carga).
    Separarlas en el tiempo baja el riesgo, pero la que se mueve termina a las 12:00: atraso de 2 h."""
    tarea = lambda i, cuad, maq, altura: {
        "id": i, "nombre": i, "zona": "Z-A", "cuadrilla": cuad, "maquina": maq, "inicio_plan": "08:00",
        "dur_min_h": 2, "dur_probable_h": 2, "dur_max_h": 2, "altura": altura, "sol": False}
    cuadrilla = lambda i: {"id": i, "nombre": i, "personas": 4, "especialidad": "x", "hora_llegada": "08:00"}
    return OptimizarPeticion.model_validate({
        "plan": {
            "obra": {"id": "O", "nombre": "a mano", "fecha": "2026-12-19"},
            "zonas": [{"id": "Z-A", "nombre": "A", "exterior": False, "capacidad_personas": 20}],
            "cuadrillas": [cuadrilla("C-1"), cuadrilla("C-2")],
            "maquinas": [{"id": "M-1", "tipo": "grua", "zona_base": "Z-A", "desde": "08:00", "hasta": "18:00",
                          "carga_suspendida": True}],
            "tareas": [tarea("T-1", "C-1", None, True), tarea("T-2", "C-2", "M-1", False)]},
        "atraso_max_h": atraso_max_h, "n_sim": 300, "semilla": 1})


def test_a_mano_sin_atraso_permitido_deja_el_plan_base():
    r = optimizador.optimizar(caso_a_mano(0.0))
    assert r["recomendado"] == "E-00"


def test_a_mano_con_atraso_permitido_separa_las_cuadrillas():
    r = optimizador.optimizar(caso_a_mano(3.0))
    rec = next(e for e in r["escenarios"] if e["id"] == r["recomendado"])
    base = r["escenarios"][0]
    assert rec["id"] != "E-00" and rec["riesgo"] < base["riesgo"]
    assert rec["atraso_h"] == 2.0 and rec["termino_p50"] == "12:00"
    assert len(rec["cambios"]) == 1 and rec["cambios"][0]["a"] == "10:00"   # una cuadrilla espera a la otra


def test_forma_igual_al_ejemplo():
    r = optimizador.optimizar(peticion_ejemplo())
    assert claves(cargar("optimizar_respuesta.json")) <= claves(r)
    assert r["es_ejemplo"] is False


def test_reproducible_con_semilla():
    assert optimizador.optimizar(peticion_ejemplo()) == optimizador.optimizar(peticion_ejemplo())


def test_base_primero_y_recomendado_respeta_el_atraso():
    for limite in (0.0, 0.5, 2.0):
        r = optimizador.optimizar(peticion_ejemplo(atraso_max_h=limite))
        base, rec = r["escenarios"][0], next(e for e in r["escenarios"] if e["id"] == r["recomendado"])
        assert base["id"] == "E-00" and base["cambios"] == [] and base["reduccion_pct"] == 0
        assert rec["atraso_h"] <= limite
        assert rec["riesgo"] <= base["riesgo"]


def test_no_dominados_son_consistentes():
    r = optimizador.optimizar(peticion_ejemplo(atraso_max_h=2.0))
    esc = r["escenarios"]
    for e in esc:
        dominado = any(o["riesgo"] <= e["riesgo"] and o["atraso_h"] <= e["atraso_h"]
                       and (o["riesgo"] < e["riesgo"] or o["atraso_h"] < e["atraso_h"]) for o in esc)
        assert e["no_dominado"] == (not dominado)


def test_restricciones_de_los_cambios():
    p = peticion_ejemplo(atraso_max_h=2.0)
    plan = p.plan
    por_id = {t.id: t for t in plan.tareas}
    r = optimizador.optimizar(p)
    for e in r["escenarios"]:
        estado = {c["tarea"]: c["a"] for c in e["cambios"]}
        for c in e["cambios"]:
            t = por_id[c["tarea"]]
            h = int(c["a"][:2])
            assert not t.fija, "una tarea fija no se mueve"
            assert c["de"] == t.inicio_plan and c["a"] != c["de"]
            assert not 13 <= h < 14, "nadie parte en la colación"
            for d in t.depende_de:  # no parte antes de que termine lo que necesita
                fin_dep = int(estado.get(d, por_id[d].inicio_plan)[:2]) + por_id[d].dur_probable_h
                assert h >= fin_dep - 1e-9


def test_no_esconde_trabajo_fuera_de_la_ventana():
    """Bajar el riesgo empujando trabajo pasadas las 18:00 no es una mejora: el modelo no mide ahí."""
    p = peticion_ejemplo(atraso_max_h=100.0)
    r = optimizador.optimizar(p)
    base = optimizador._evaluar(p.plan, {}, p.observado, p.clima, p.n_sim, 7)
    for e in r["escenarios"]:
        ev = optimizador._evaluar(p.plan, {c["tarea"]: c["a"] for c in e["cambios"]}, p.observado, p.clima, p.n_sim, 7)
        assert ev.fuera <= base.fuera + 1e-6, e["id"]


def test_mejor_que_el_azar():
    """La búsqueda debe superar a 300 planes al azar con las mismas restricciones y atraso permitido."""
    p = peticion_ejemplo(atraso_max_h=0.5)
    r = optimizador.optimizar(p)
    mejor = min(e["riesgo"] for e in r["escenarios"] if e["atraso_h"] <= 0.5)
    rng = np.random.default_rng(0)
    base = optimizador._evaluar(p.plan, {}, p.observado, p.clima, p.n_sim, 7)
    al_azar = []
    for _ in range(300):
        estado = {}
        for _ in range(rng.integers(1, 5)):
            movs = list(optimizador._movimientos(p.plan, estado))
            t, h = movs[rng.integers(len(movs))]
            estado = dict(optimizador._con_cambio(p.plan, estado, t, h))
        ev = optimizador._evaluar(p.plan, estado, p.observado, p.clima, p.n_sim, 7)
        if ev.p50 - base.p50 <= 0.5 and ev.fuera <= base.fuera + 1e-6:
            al_azar.append(ev.riesgo)
    assert al_azar and mejor <= min(al_azar) * 1.001


def test_endpoint_en_modo_real(monkeypatch):
    monkeypatch.setattr(main, "MODO", "real")
    r = cliente.post("/optimizar", json=cargar("optimizar_peticion.json") | {"n_sim": 300})
    assert r.status_code == 200, r.text
    cuerpo = r.json()
    assert cuerpo["es_ejemplo"] is False and cuerpo["duracion_ms"] > 0
    assert cuerpo["recomendado"] in {e["id"] for e in cuerpo["escenarios"]}


def test_rechaza_peticion_invalida():
    peticion = cargar("optimizar_peticion.json")
    peticion["plan"]["tareas"][0]["zona"] = "Z-X"
    assert cliente.post("/optimizar", json=peticion).status_code == 422
