# Motor de riesgo

FastAPI en el puerto 8000. Con `MOTOR_MODO=ejemplo` (por defecto) valida cada petición contra el contrato y devuelve las respuestas de `docs/ejemplos/`. Con `MOTOR_MODO=real` usa `app/simulador.py` (pendiente) y debe devolver la misma forma.

| Archivo | Qué hay |
|---|---|
| `app/modelos.py` | El contrato de entrada en Pydantic |
| `app/factores.py` | Tasas base, multiplicadores, peligro → factor, TGBH (provisionales) |
| `app/simulador.py` | Monte Carlo y optimizador reales, con el plan paso a paso |
| `tests/test_contrato.py` | Ejemplos válidos, rechazos 422 y forma de la respuesta |

| Ruta | Petición de ejemplo | Respuesta de ejemplo |
|---|---|---|
| `GET /salud` | — | `salud.json` |
| `POST /simular` | `simular_peticion.json` | `simular_respuesta.json` |
| `POST /optimizar` | `optimizar_peticion.json` | `optimizar_respuesta.json` |

Una petición que no cumple el contrato (zona inexistente, hora mal escrita, peligro desconocido) recibe 422 con el campo que falla. Documentación interactiva: http://localhost:8000/docs

## Correr en local

```bash
python -m venv .venv
.venv/Scripts/activate            # Mac/Linux: source .venv/bin/activate
pip install -r requirements-dev.txt
uvicorn app.main:app --reload --port 8000
python -m pytest                  # pruebas del contrato
```

Probar con el ejemplo:

```bash
curl -X POST http://localhost:8000/simular -H "Content-Type: application/json" -d @../docs/ejemplos/simular_peticion.json
```
