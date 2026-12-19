"""El catálogo de fuentes: cubre todo parámetro del modelo, no inventa fuentes y no se desfasa del ejemplo."""
import json

from app import factores as fx
from app import fuentes
from app.main import EJEMPLOS

from .test_contrato import claves


def test_cubre_todos_los_parametros():
    ids = {p["id"] for p in fuentes.catalogo()["parametros"]}
    assert ids == {"LAMBDA0", *fx.F, *fx.PENDIENTE}


def test_lo_sin_fuente_se_declara_criterio():
    c = fuentes.catalogo()
    for p in c["parametros"]:
        assert p["con_fuente"] == (p["tipo"] != "criterio")
        if not p["con_fuente"]:
            assert p["cita"]["fuente"] == fuentes.SIN_FUENTE
            assert "criterio del equipo, sin fuente" in p["cita"]["fragmento"]
    assert c["resumen"]["ids_criterio"] == sorted(c["resumen"]["ids_criterio"], key=list(fx.F).index)
    assert set(c["resumen"]["ids_criterio"]) == {k for k, (t, _) in fx.FUENTES.items() if t == "criterio"}


def test_la_cita_tiene_la_forma_de_la_recomendacion():
    ejemplo = json.loads((EJEMPLOS / "recomendacion.json").read_text(encoding="utf-8"))["citas"][0]
    for p in fuentes.catalogo()["parametros"]:
        assert list(p["cita"]) == list(ejemplo)
        assert p["cita"]["fragmento"]


def test_el_valor_sale_del_codigo():
    por_id = {p["id"]: p for p in fuentes.catalogo()["parametros"]}
    assert por_id["altura"]["valor"] == fx.F["altura"]
    assert por_id["LAMBDA0"]["valor"] == fx.LAMBDA0
    assert por_id["calor"]["valor"] == fx.PENDIENTE["calor"]


def test_el_ejemplo_esta_al_dia():
    """Si cambias un parámetro o su fuente: python -m app.fuentes (desde motor/) y commit del JSON."""
    ejemplo = json.loads((EJEMPLOS / "fuentes.json").read_text(encoding="utf-8"))
    assert ejemplo == json.loads(json.dumps(fuentes.catalogo()))
    assert claves(ejemplo) == claves(fuentes.catalogo())
