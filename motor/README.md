# Motor de riesgo

FastAPI en el puerto 8000. Con `MOTOR_MODO=ejemplo` (por defecto) valida cada petición contra el contrato y devuelve las respuestas de `docs/ejemplos/`. Con `MOTOR_MODO=real`, `/simular` usa el Monte Carlo de `app/simulador.py` (misma forma de respuesta); `/optimizar` sigue con el ejemplo hasta que exista el optimizador real.

| Archivo | Qué hay |
|---|---|
| `app/modelos.py` | El contrato de entrada en Pydantic |
| `app/factores.py` | Tasas base, multiplicadores, peligro → factor, TGBH (provisionales) |
| `app/simulador.py` | Monte Carlo vectorizado: calendario con incertidumbre, exposición por zona y hora, factores, probabilidad y aportes |
| `tests/` | Contrato (ejemplos, rechazos 422, forma) y simulador (caso a mano, semilla, conflictos, observación) |
| `verificar.py` | Velocidad, reproducibilidad, convergencia, 3 conflictos, efecto de la cámara y sensibilidad ±50% |

| Ruta | Petición de ejemplo | Respuesta de ejemplo |
|---|---|---|
| `GET /salud` | — | `salud.json` |
| `POST /simular` | `simular_peticion.json` | `simular_respuesta.json` |
| `POST /optimizar` | `optimizar_peticion.json` | `optimizar_respuesta.json` |

Una petición que no cumple el contrato (zona inexistente, hora mal escrita, peligro desconocido) recibe 422 con el campo que falla. Documentación interactiva: http://localhost:8000/docs

## RAG documental

El RAG vive dentro del motor y se expone como `POST /buscar_normativa`. Es reutilizable por el agente general, pero no genera respuestas ni reemplaza al modelo de lenguaje.

Preparación:

```bash
cp .env.example .env
docker compose up -d db
pip install -r motor/requirements.txt
set RAG_CORPUS_DIR=C:\Users\ferna\Documents\GitHub\obsidian_Hackathon_CCHC\05 Agente\documentos rag
python -m app.rag.ingest
```

Ejecutar desde `motor/`:

```bash
python -m pytest
uvicorn app.main:app --reload --port 8000
```

Ejemplo:

```bash
curl -X POST http://localhost:8000/buscar_normativa ^
  -H "Content-Type: application/json" ^
  -d "{\"consulta\":\"trabajo en altura y elementos de proteccion personal\",\"limite\":5}"
```

Variables principales:

- `RAG_CORPUS_DIR`: carpeta raíz que contiene los PDF.
- `RAG_EMBEDDING_PROVIDER`: `sentence_transformers` u `openai_compatible`.
- `RAG_EMBEDDING_MODEL`: modelo configurable.
- `RAG_EMBEDDING_DIMENSION`: debe coincidir con el modelo.
- `RAG_CHUNK_SIZE` y `RAG_CHUNK_OVERLAP`: tamaño y solapamiento.
- `RAG_DISTANCE_THRESHOLD`: distancia máxima aceptada.
- `RAG_DB_HOST`, `RAG_DB_PORT`, `RAG_DB_NAME`, `RAG_DB_USER`, `RAG_DB_PASSWORD`.

Los fragmentos se almacenan en `rag_documentos` y `rag_fragmentos` con página de origen, tipo, temática y hash del PDF. La ingesta vuelve a ejecutarse de forma segura: omite PDFs ya procesados con el mismo modelo y dimensión.

## Correr en local

```bash
python -m venv .venv
.venv/Scripts/activate            # Mac/Linux: source .venv/bin/activate
pip install -r requirements-dev.txt
uvicorn app.main:app --reload --port 8000
python -m pytest                  # pruebas
python verificar.py               # verificación del simulador
MOTOR_MODO=real uvicorn app.main:app --port 8000   # motor real (PowerShell: $env:MOTOR_MODO="real")
```

Probar con el ejemplo:

```bash
curl -X POST http://localhost:8000/simular -H "Content-Type: application/json" -d @../docs/ejemplos/simular_peticion.json
```
