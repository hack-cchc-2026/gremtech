# Motor de riesgo

FastAPI en el puerto 8000. Con `MOTOR_MODO=ejemplo` (por defecto) valida cada petición contra el contrato y devuelve las respuestas de `docs/ejemplos/`. Con `MOTOR_MODO=real`, `/simular` usa el Monte Carlo de `app/simulador.py` (misma forma de respuesta); `/optimizar` usa `app/optimizador.py`: prueba cambios de hora de las tareas, simula cada plan con las mismas jornadas y recomienda el de menor riesgo con atraso bajo el límite.

| Archivo | Qué hay |
|---|---|
| `app/modelos.py` | El contrato de entrada en Pydantic |
| `app/factores.py` | Tasa base (SUSESO 2024), multiplicadores, calor y fatiga, clima real; cada valor con su fuente en `FUENTES` |
| `app/simulador.py` | Monte Carlo vectorizado: calendario con incertidumbre, exposición por zona y hora, factores, probabilidad y aportes |
| `app/rag/` | RAG documental opcional: extrae PDF, los parte, guarda embeddings en pgvector y busca (`POST /buscar_normativa`) |
| `tests/` | Contrato (ejemplos, rechazos 422, forma) y simulador (caso a mano, semilla, conflictos, observación) |
| `verificar.py` | Velocidad, reproducibilidad, convergencia, 3 conflictos, efecto de la cámara y sensibilidad ±50% |

| Ruta | Petición de ejemplo | Respuesta de ejemplo |
|---|---|---|
| `GET /salud` | — | `salud.json` |
| `POST /simular` | `simular_peticion.json` | `simular_respuesta.json` |
| `POST /optimizar` | `optimizar_peticion.json` | `optimizar_respuesta.json` |
| `GET /fuentes` | — | `fuentes.json` (fuente de cada parámetro, para citar) |
| `POST /buscar_normativa` | `{"consulta": "trabajo en altura", "limite": 5}` | `{evidencia_suficiente, consulta, fragmentos[], mensaje}`; 503 si el RAG está apagado o sin base |

Una petición que no cumple el contrato (zona inexistente, hora mal escrita, peligro desconocido) recibe 422 con el campo que falla. Documentación interactiva: http://localhost:8000/docs

## RAG documental (opcional)

`POST /buscar_normativa` busca fragmentos de PDF normativos por similitud (pgvector). No genera respuestas ni reemplaza al modelo: devuelve fragmentos con documento, página y distancia, o `evidencia_suficiente: false` si nada pasa el umbral. Está **apagado por defecto** (`RAG_EMBEDDING_PROVIDER=desactivado`): responde 503 y el backend usa su búsqueda por palabras en `comun.normativa_rag`.

Encenderlo:

```bash
# 1. Embeddings locales: traen torch (CPU) y al primer uso bajan el modelo de HuggingFace
pip install torch --index-url https://download.pytorch.org/whl/cpu
pip install -r requirements-rag.txt
# 2. Base levantada (docker compose up -d db) y los PDF en una carpeta local, fuera del repo
RAG_EMBEDDING_PROVIDER=sentence_transformers RAG_CORPUS_DIR=./corpus-rag python -m app.rag.ingest
# 3. Motor con el RAG encendido (en Docker: RAG_EMBEDDINGS=true al construir)
RAG_EMBEDDING_PROVIDER=sentence_transformers uvicorn app.main:app --port 8000
```

La ingesta guarda en `rag_documentos` y `rag_fragmentos` (esquema `public`) la página de origen, tipo, temática y hash del PDF; se puede repetir: omite los PDF ya procesados con el mismo modelo y dimensión. Variables: `RAG_CORPUS_DIR`, `RAG_EMBEDDING_PROVIDER` (`desactivado`, `sentence_transformers` u `openai_compatible`), `RAG_EMBEDDING_MODEL`, `RAG_EMBEDDING_DIMENSION` (debe coincidir con el modelo), `RAG_CHUNK_SIZE`, `RAG_CHUNK_OVERLAP`, `RAG_DISTANCE_THRESHOLD` y `RAG_DB_*`.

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
