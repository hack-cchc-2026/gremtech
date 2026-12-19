import os
from pathlib import Path

import pytest

pymupdf = pytest.importorskip("pymupdf")

from app.rag.chunking import generar_chunks, partir_texto
from app.rag.extraction import extraer_pdf, limpiar_texto
from app.main import app
from fastapi.testclient import TestClient


def test_limpia_texto_pdf():
    texto = "Texto\r\n\r\n\r\n  con   espacios\x00"
    assert limpiar_texto(texto) == "Texto\n\ncon espacios"


def test_particion_con_solapamiento():
    texto = "A" * 1000 + "\n\n" + "B" * 100
    partes = partir_texto(texto, tamano=300, solapamiento=50)
    assert len(partes) > 1
    assert all(len(parte) <= 300 for parte in partes)


def test_extrae_pdf_y_conserva_pagina(tmp_path: Path):
    ruta = tmp_path / "ds44 prueba.pdf"
    pdf = pymupdf.open()
    pagina = pdf.new_page()
    pagina.insert_text((72, 72), "Artículo 1. Este es texto de prueba.")
    pdf.save(ruta)
    pdf.close()

    documento = extraer_pdf(ruta)
    chunks = generar_chunks(documento, tamano=100, solapamiento=20)

    assert documento.documento_hash
    assert documento.paginas[0].numero_pagina == 1
    assert chunks
    assert chunks[0].pagina_desde == 1
    assert chunks[0].id


def test_extrae_corpus_real_observado():
    """Solo corre si RAG_CORPUS_DIR apunta a una carpeta local con los PDF (no están en el repo)."""
    corpus = Path(os.getenv("RAG_CORPUS_DIR") or "")
    if not os.getenv("RAG_CORPUS_DIR") or not corpus.is_dir():
        pytest.skip("RAG_CORPUS_DIR no apunta a una carpeta con PDF")
    resultados = []
    for ruta in corpus.rglob("*.pdf"):
        try:
            documento = extraer_pdf(ruta)
            resultados.append((ruta.name, len(documento.paginas)))
        except Exception as exc:
            resultados.append((ruta.name, f"error: {exc}"))
    assert len([item for item in resultados if isinstance(item[1], int)]) >= 1


def test_buscar_normativa_sin_evidencia(monkeypatch):
    class RagFake:
        def inicializar_base(self):
            pass

        def buscar(self, **kwargs):
            return {
                "evidencia_suficiente": False,
                "consulta": kwargs["consulta"],
                "fragmentos": [],
                "mensaje": "No se encontró información documental suficiente para esta consulta.",
            }

    monkeypatch.setattr("app.main._rag_service", RagFake())
    monkeypatch.setattr("app.main._rag_base_lista", False)
    cliente = TestClient(app)
    respuesta = cliente.post("/buscar_normativa", json={
        "consulta": "obligaciones inexistentes",
        "limite": 5,
    })
    assert respuesta.status_code == 200
    cuerpo = respuesta.json()
    assert cuerpo["evidencia_suficiente"] is False
    assert cuerpo["fragmentos"] == []


def test_buscar_normativa_valida_consulta_vacia():
    cliente = TestClient(app)
    respuesta = cliente.post("/buscar_normativa", json={"consulta": ""})
    assert respuesta.status_code == 422


def test_buscar_normativa_informa_error_de_conexion(monkeypatch):
    class RagCaido:
        def inicializar_base(self):
            raise RuntimeError("PostgreSQL no disponible")

    monkeypatch.setattr("app.main._rag_service", RagCaido())
    monkeypatch.setattr("app.main._rag_base_lista", False)
    cliente = TestClient(app)
    respuesta = cliente.post("/buscar_normativa", json={
        "consulta": "medidas de seguridad",
    })
    assert respuesta.status_code == 503
    assert "RAG no disponible" in respuesta.json()["detail"]


def test_proveedor_desactivado_no_carga_nada():
    from app.rag.embeddings import crear_provider

    with pytest.raises(RuntimeError, match="desactivado"):
        crear_provider("desactivado", "x", 384)


def test_buscar_normativa_desactivado_responde_503(monkeypatch):
    monkeypatch.setenv("RAG_EMBEDDING_PROVIDER", "desactivado")
    monkeypatch.setattr("app.main._rag_service", None)
    monkeypatch.setattr("app.main._rag_base_lista", False)
    respuesta = TestClient(app).post("/buscar_normativa", json={"consulta": "trabajo en altura"})
    assert respuesta.status_code == 503
    assert "desactivado" in respuesta.json()["detail"]
