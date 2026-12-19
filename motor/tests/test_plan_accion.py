"""Plan de acción desde la normativa: solo oraciones que imponen una obligación, con su fuente."""
from fastapi.testclient import TestClient

from app.main import app
from app.rag.plan import es_medida, extraer_medidas, plan_desde_busqueda

TEXTO = (
    "Artículo 53. El empleador deberá proporcionar a sus trabajadores, libres de costo, los elementos "
    "de protección personal adecuados al riesgo a cubrir. Este artículo tiene historia. "
    "Artículo 54. Se prohíbe el ingreso a la faena de personas que no porten el casco de seguridad."
)


def frag(texto, pagina=12, documento="DS 594"):
    return {"texto": texto, "documento": documento, "pagina_desde": pagina, "pagina_hasta": pagina, "relevancia": 0.8}


def test_reconoce_obligaciones_y_descarta_lo_demas():
    assert es_medida("El empleador deberá proporcionar los elementos de protección personal sin costo.")
    assert es_medida("Se prohíbe el ingreso a la faena de personas que no porten el casco de seguridad.")
    assert not es_medida("Este artículo tiene una larga historia en la legislación chilena del trabajo.")
    assert not es_medida("Deberá.")  # demasiado corta para ser una medida


def test_extrae_medidas_textuales_con_fuente_y_sin_repetir():
    medidas = extraer_medidas([frag(TEXTO), frag(TEXTO, pagina=13)], maximo=5)
    assert [m["medida"][:13] for m in medidas] == ["Artículo 53. ", "Artículo 54. "]
    assert all(m["documento"] == "DS 594" and m["pagina_desde"] == 12 for m in medidas)
    # Cada medida aparece tal cual en la fuente: nada redactado.
    assert all(m["medida"] in " ".join(TEXTO.split()) for m in medidas)


def test_sin_evidencia_no_hay_plan():
    plan = plan_desde_busqueda({"evidencia_suficiente": False, "consulta": "x", "fragmentos": [frag(TEXTO)]})
    assert plan["evidencia_suficiente"] is False and plan["medidas"] == []


def test_endpoint_plan_accion(monkeypatch):
    class RagFake:
        def inicializar_base(self):
            pass

        def buscar(self, **kwargs):
            return {"evidencia_suficiente": True, "consulta": kwargs["consulta"], "fragmentos": [frag(TEXTO)]}

    monkeypatch.setattr("app.main._rag_service", RagFake())
    monkeypatch.setattr("app.main._rag_base_lista", False)
    r = TestClient(app).post("/plan_accion", json={"consulta": "uso de casco", "limite": 1})
    assert r.status_code == 200
    cuerpo = r.json()
    assert cuerpo["evidencia_suficiente"] is True
    assert len(cuerpo["medidas"]) == 1 and cuerpo["medidas"][0]["documento"] == "DS 594"


def test_endpoint_plan_accion_desactivado_responde_503(monkeypatch):
    monkeypatch.setenv("RAG_EMBEDDING_PROVIDER", "desactivado")
    monkeypatch.setattr("app.main._rag_service", None)
    monkeypatch.setattr("app.main._rag_base_lista", False)
    r = TestClient(app).post("/plan_accion", json={"consulta": "trabajo en altura"})
    assert r.status_code == 503
