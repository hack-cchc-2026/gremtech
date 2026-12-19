# Motor de riesgo

FastAPI en el puerto 8000. Con `MOTOR_MODO=ejemplo` (por defecto) valida cada petición contra el contrato y devuelve las respuestas de `docs/ejemplos/`. Con `MOTOR_MODO=real`, `/simular` usa el Monte Carlo de `app/simulador.py` (misma forma de respuesta); `/optimizar` usa `app/optimizador.py`: prueba cambios de hora de las tareas, simula cada plan con las mismas jornadas y recomienda el de menor riesgo con atraso bajo el límite.

| Archivo | Qué hay |
|---|---|
| `app/modelos.py` | El contrato de entrada en Pydantic |
| `app/factores.py` | Tasa base (SUSESO 2024), multiplicadores, calor y fatiga, clima real; cada valor con su fuente en `FUENTES` |
| `app/simulador.py` | Monte Carlo vectorizado: calendario con incertidumbre, exposición por zona y hora, factores, probabilidad y aportes |
| `tests/` | Contrato (ejemplos, rechazos 422, forma) y simulador (caso a mano, semilla, conflictos, observación) |
| `verificar.py` | Velocidad, reproducibilidad, convergencia, 3 conflictos, efecto de la cámara y sensibilidad ±50% |

| Ruta | Petición de ejemplo | Respuesta de ejemplo |
|---|---|---|
| `GET /salud` | — | `salud.json` |
| `POST /simular` | `simular_peticion.json` | `simular_respuesta.json` |
| `POST /optimizar` | `optimizar_peticion.json` | `optimizar_respuesta.json` |
| `GET /fuentes` | — | `fuentes.json` (fuente de cada parámetro, para citar) |

Una petición que no cumple el contrato (zona inexistente, hora mal escrita, peligro desconocido) recibe 422 con el campo que falla. Documentación interactiva: http://localhost:8000/docs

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
