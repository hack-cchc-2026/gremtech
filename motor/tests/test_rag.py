from pathlib import Path

import pymupdf

from app.rag.chunking import generar_chunks, partir_texto
from app.rag.extraction import extraer_pdf, limpiar_texto, metadata_por_nombre
from app.main import app
from fastapi.testclient import TestClient


def test_limpia_texto_pdf():
    texto = "Texto\r\n\r\n\r\n  con   espacios\x00"
    assert limpiar_texto(texto) == "Texto\n\ncon espacios"


def test_metadata_clasifica_catalogo_y_guias_especializadas():
    catalogo = metadata_por_nombre("trabajo en alturas mutual.pdf")
    altura = metadata_por_nombre(
        "guia-de-implementacion-lista-de-verificacion-para-trabajos-en-altura.pdf"
    )
    mehm = metadata_por_nombre("Guia-Elaboracion-Programa-Preventivo-Seguridad-en-MEHM-v0-2022.pdf")

    assert catalogo[1:3] == ("catalogo", "capacitacion en seguridad y salud ocupacional")
    assert altura[1:3] == ("guia tecnica", "trabajo en altura y prevencion de caidas")
    assert mehm[0] == "Instituto de Salud Pública"
    assert mehm[3] == "2023"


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
    corpus = Path(
        r"C:\Users\ferna\Documents\GitHub\obsidian_Hackathon_CCHC\05 Agente\documentos rag"
    )
    if not corpus.is_dir():
        return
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
    cliente = TestClient(app)
    respuesta = cliente.post("/buscar_normativa", json={
        "consulta": "medidas de seguridad",
    })
    assert respuesta.status_code == 503
    assert "RAG no disponible" in respuesta.json()["detail"]
