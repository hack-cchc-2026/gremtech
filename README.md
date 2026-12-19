# Gremtech

Proyecto de **Gremtech** para el Hack 2026 CChC · Track: Agentes para la obra.

**Anticipar caídas y golpes en obra sin detener el trabajo.** Una cámara que acompaña al trabajador ve lo que pasa en terreno. Un motor de simulación calcula el riesgo de cada zona y hora del día, y un agente con Claude propone cómo reordenar la jornada para bajar ese riesgo con el menor atraso. Una persona aprueba cada cambio.

## Qué resuelve

Los planes de obra se arman pensando en el avance, no en la exposición al riesgo. Cuando una grúa iza sobre una cuadrilla o un hormigonado cae a pleno sol de la tarde, nadie lo ve hasta que ocurre. Las cámaras fijas cubren pocos puntos y las cámaras de casco que existen hoy sirven para documentar el avance, no para prevenir.

Este sistema:
- ve la obra desde el casco o el pecho del trabajador;
- calcula el riesgo **antes** de que pase, sobre el plan del día;
- compara alternativas (mover una tarea, separar cuadrillas, pasar al horario fresco lo más expuesto);
- recomienda la de menor riesgo y menor atraso, y explica por qué con la normativa;
- protege la privacidad: quien no dio su consentimiento aparece censurado.

## Cómo funciona

Dos agentes que se hablan, con una persona al medio:

```
  AGENTE DE TERRENO                                   AGENTE GENERAL
  cámara en casco o pecho                              motor Monte Carlo + Claude
  ┌─────────────────────────┐   observaciones    ┌──────────────────────────────┐
  │ detecta personas, EPP,  │ ─────────────────▶ │ riesgo por zona y hora       │
  │ escalera, carga,        │   alerta grave     │ compara escenarios           │
  │ material desordenado    │ ─────────────────▶ │ recomienda plan + instrucc.  │
  │ lee QR: zona, rol       │                    └──────────────┬───────────────┘
  │ censura sin consent.    │                                   │ borrador
  │ alerta y habla al       │   instrucción aprobada    ┌───────▼────────┐
  │ portador                │ ◀──────────────────────── │  Jefe de obra  │
  └─────────────────────────┘   "Zona B restringida"    │ aprueba/rechaza│
                                                        └────────────────┘
```

1. **Terreno.** Una webcam en el casco o el pecho, conectada a un notebook con GPU, detecta personas, casco, chaleco, escaleras, cargas y material desordenado. Lee códigos QR de zona y de trabajador: el QR dice quién es y su rol (constructor, soldador, operador, ingeniero, prevencionista, supervisor). Quien no tiene un consentimiento vigente aparece censurado y genera una alerta. El video no se guarda.
2. **Riesgo.** Con el plan del día (un Excel con zonas, cuadrillas, máquinas y tareas), el pronóstico de temperatura y lo que ve la cámara, el motor simula miles de jornadas posibles. Para cada zona y hora calcula la probabilidad de una caída o un golpe y qué factores la explican: altura, carga suspendida, calor, fatiga, hacinamiento, falta de EPP o desorden.
3. **Escenarios.** El motor prueba cambios al plan y se queda con los que bajan el riesgo sin atrasar más de lo permitido.
4. **Recomendación.** El agente general (Claude) toma esos números, escribe la recomendación, cita la normativa (DS 594, Ley 16.744 y NCh) y propone instrucciones para terreno. Ningún número lo inventa el modelo: todos vienen del motor.
5. **Aprobación.** El jefe de obra aprueba o rechaza con un motivo. Si aprueba, las instrucciones llegan al terreno: el celular del portador las lee en voz alta y la cámara avisa si alguien sin el rol permitido entra a la zona restringida.

### Modelo de riesgo

Para cada zona `z`, hora `h` y tipo de incidente `k` (caída o golpe):

```
λ_k(z,h) = personas × λ0_k × Π factores activos
P(incidente en la celda) = 1 − exp(−Σ λ)
```

Las duraciones de las tareas son inciertas (mínima, probable y máxima), así que cada simulación sortea una jornada distinta. Con miles de simulaciones salen la probabilidad por celda con su intervalo de confianza, la hora de término P50 y P90, y la comparación entre escenarios con los mismos números aleatorios. La tasa base viene de SUSESO 2024 y el calor y la fatiga de estudios publicados; los multiplicadores sin fuente están marcados como provisionales. Todo está en [`motor/app/factores.py`](motor/app/factores.py).

## Componentes

| Carpeta | Qué es | Tecnología |
|---|---|---|
| [`vision/`](vision/) | Agente de terreno: detección, QR, censura y eventos | Python, YOLO-World, ByteTrack, OpenCV |
| [`backend/`](backend/) | Eventos, alertas, trabajadores, consentimiento y el agente general | Spring Boot, Postgres con PGVector, WebSocket, Claude |
| [`motor/`](motor/) | Simulación Monte Carlo y optimizador de escenarios | Python, FastAPI, NumPy |
| [`web/`](web/) | App del jefe de obra, del prevencionista y del portador | React (Vite) |
| [`docs/`](docs/) | Contrato de datos, ejemplos JSON y obra de ejemplo | Markdown, JSON, Excel |

Las piezas se comunican según [`docs/contrato.md`](docs/contrato.md). Cada mensaje tiene un ejemplo en [`docs/ejemplos/`](docs/ejemplos/), y cada pieza puede desarrollarse contra esos ejemplos sin esperar a las demás.

| Servicio | Puerto |
|---|---|
| Motor | 8000 |
| Backend | 8080 |
| App web | 5173 |
| Postgres | 5432 |

## Obra de ejemplo

[`docs/obra_ejemplo.xlsx`](docs/obra_ejemplo.xlsx) describe un edificio de 8 pisos en obra gruesa con 4 zonas, 7 cuadrillas, 3 máquinas y 7 tareas. Trae tres conflictos que el sistema debe encontrar:

1. Hormigonado de la losa de techo de 13:00 a 17:00, a pleno sol y en altura.
2. Grúa torre izando moldajes sobre la cuadrilla de moldaje en el piso 3.
3. Descarga de fierro con grúa horquilla en el patio por donde pasan los peones.

Los valores son inventados y plausibles, a la espera de validación con expertos del sector. En la demo, una escalera representa el trabajo en altura, una silla representa una carga u objeto peligroso y unas tablas en el suelo representan material desordenado.

## Cómo correrlo

```bash
cp .env.example .env              # completar valores locales; nunca subir .env
docker compose up -d db motor     # Postgres con PGVector + motor
curl http://localhost:8000/salud
```

El motor sin Docker, y sus pruebas, en [`motor/README.md`](motor/README.md). Hoy el motor responde en modo `ejemplo` (respuestas fijas que cumplen el contrato) mientras se completa la simulación.

Para cambiar la obra o los ejemplos: editar [`docs/generar_ejemplos.py`](docs/generar_ejemplos.py) y correr `python docs/generar_ejemplos.py`.

## Privacidad

- Solo se identifica a quien firmó un consentimiento; el resto aparece censurado. El consentimiento se puede revocar.
- El video se procesa en el notebook y no se guarda. Los eventos no llevan imágenes.
- Los trabajadores se identifican con un alias y un código, no con datos personales.
- Este repositorio no contiene claves, videos ni datos personales.

## Componentes de terceros

Ultralytics YOLO-World (AGPL-3.0), OpenCV, FastAPI, NumPy, Spring Boot, Spring AI, React, PostgreSQL con PGVector, API de Claude (Anthropic) y Open-Meteo.
