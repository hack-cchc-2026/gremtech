"""Los ejemplos de docs/ejemplos/ cumplen el contrato y la API responde con su forma."""
import copy
import json

from fastapi.testclient import TestClient

from app.main import EJEMPLOS, app

cliente = TestClient(app)


def cargar(nombre):
    return json.loads((EJEMPLOS / nombre).read_text(encoding="utf-8"))


def test_salud():
    r = cliente.get("/salud")
    assert r.status_code == 200
    assert r.json()["estado"] == "ok"


def test_simular_con_ejemplo():
    r = cliente.post("/simular", json=cargar("simular_peticion.json"))
    assert r.status_code == 200, r.text
    cuerpo = r.json()
    assert {"riesgo_jornada", "celdas", "termino", "convergencia"} <= cuerpo.keys()
    assert len(cuerpo["celdas"]) == 4 * 10  # 4 zonas x 10 horas


def test_optimizar_con_ejemplo():
    r = cliente.post("/optimizar", json=cargar("optimizar_peticion.json"))
    assert r.status_code == 200, r.text
    cuerpo = r.json()
    ids = {e["id"] for e in cuerpo["escenarios"]}
    assert cuerpo["recomendado"] in ids and "E-00" in ids


def test_rechaza_referencia_rota():
    peticion = copy.deepcopy(cargar("simular_peticion.json"))
    peticion["plan"]["tareas"][0]["zona"] = "Z-X"
    r = cliente.post("/simular", json=peticion)
    assert r.status_code == 422
    assert "Z-X" in r.text


def test_rechaza_peligro_desconocido():
    peticion = copy.deepcopy(cargar("simular_peticion.json"))
    peticion["observado"][0]["peligros"] = ["cono"]
    assert cliente.post("/simular", json=peticion).status_code == 422


def test_rechaza_rol_desconocido():
    peticion = copy.deepcopy(cargar("simular_peticion.json"))
    peticion["plan"]["trabajadores"][0]["rol"] = "astronauta"
    assert cliente.post("/simular", json=peticion).status_code == 422


def test_cada_peligro_activa_un_factor():
    from typing import get_args

    from app.factores import AFECTA, F, PELIGRO_A_FACTOR, PENDIENTE
    from app.modelos import CodigoPeligro

    assert set(get_args(CodigoPeligro)) == set(PELIGRO_A_FACTOR)
    assert set(PELIGRO_A_FACTOR.values()) <= set(F)
    assert set(F) | set(PENDIENTE) == set(AFECTA)


def claves(d, prefijo=""):
    """Todas las rutas de claves de un JSON (listas: se mira el primer elemento)."""
    out = set()
    if isinstance(d, dict):
        for k, v in d.items():
            out |= {prefijo + k} | claves(v, prefijo + k + ".")
    elif isinstance(d, list) and d and isinstance(d[0], (dict, list)):
        out |= claves(d[0], prefijo)
    return out


def test_forma_de_la_respuesta():
    """Sirve para el modo real: la respuesta debe tener las mismas claves que el ejemplo."""
    r = cliente.post("/simular", json=cargar("simular_peticion.json")).json()
    esperado = claves(cargar("simular_respuesta.json")) - {"celdas.aportes." + f for f in
                                                         ("altura", "maquina_carga", "cercania", "no_identificada",
                                                          "sin_epp", "calor", "fatiga",
                                                          "hacinamiento", "desorden")}
    assert esperado <= claves(r)


def test_fuentes():
    r = cliente.get("/fuentes")
    assert r.status_code == 200
    cuerpo = r.json()
    assert cuerpo["resumen"]["parametros"] == len(cuerpo["parametros"]) == 10
    assert cuerpo["resumen"]["con_fuente"] + cuerpo["resumen"]["criterio"] == 10
