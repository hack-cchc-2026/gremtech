# Visión · agente de terreno

Webcam 2K por USB → YOLO-World + ByteTrack + lectura de QR → censura en el notebook → evento JSON al backend.

- Entrada: webcam a 1280x720, 30 cuadros por segundo, **o un archivo de video** (`--fuente obra.mp4`) con el mismo código; el evento lleva `fuente`.
- Clases: `person`, `hard hat`, `safety vest`, `ladder`, `chair` (la silla es el "objeto peligroso" de la demo), `wooden planks`, `bricks`, `box` (3 o más en el suelo = `material_desordenado`).
- Rol de cada persona: sale de su QR (`TRAB:W-001`), no de la apariencia. `color_casco` es solo una pista.
- Salida: `POST {BACKEND_URL}/api/eventos` con el formato de `docs/ejemplos/observacion.json`.
- Consentimientos: `GET {BACKEND_URL}/api/consentimientos/vigentes` cada 10 s (`docs/ejemplos/consentimientos_vigentes.json`).
- Agente de terreno: `GET {BACKEND_URL}/api/restricciones/vigentes` cada 10 s; si alguien sin rol permitido entra a una zona restringida, marcarlo para la alerta `ZONA_RESTRINGIDA`. Confirmar cada instrucción con `POST /api/instrucciones/{id}/acuse`.
- Medición con fotos de obras reales (sábado): unas 100 imágenes de SODA (arxiv.org/abs/2202.09554) o CHV (github.com/ZijianWang-ZW/PPE_detection). Revisar la licencia antes de usarlas y no subirlas al repo.
- Mientras el backend no exista, imprime los eventos o envíalos a un archivo.

Contrato completo: `docs/contrato.md`.

## Cómo correrlo

Con el venv de visión (Python 3.12, `vision/requirements.txt`). El detector sale de `--modelo` o `VISION_MODELO`, y el de segmentación de `--modelo-seg` o `VISION_MODELO_SEG`; si falta uno, el programa se detiene con un error.

```powershell
$env:VISION_MODELO = "C:\ruta\a\yolov8s-worldv2.pt"
$env:VISION_MODELO_SEG = "C:\ruta\a\yolo11n-seg.pt"
python vision/main.py --fuente 0 --mostrar               # webcam 0, ventana con recuadros y QR (q o Esc para salir)
python vision/main.py --fuente 0 --censura caja          # pixela el recuadro completo, sin modelo de segmentación
python vision/main.py --fuente obra.mp4 --salida eventos.jsonl
python -m unittest discover -s vision/tests              # pruebas, sin modelos ni cámara
```

- Los pesos de CLIP se toman de `weights\clip` junto al modelo.
- Los eventos salen como JSONL por stdout (o a `--salida`); los mensajes de estado van a stderr.
- Módulos: `captura.py`, `detector.py` (YOLO-World + ByteTrack), `qr.py` (incluye `PELIGRO:*` y `MAQ:*`), `qr_cliente.py` (`ClienteQR` + `EscuchaConsentimientosWS`), `reglas.py` (casco, chaleco, `cerca_de`, QR, `rol` de vigentes), `consentimientos.py` (polling `If-None-Match`/`304`, `incluir_detalle=true`, `X-Camara`, TTL fail-closed y push WS), `enviador.py` (`POST /api/eventos`), `segmentacion.py`, `censura.py` y `evento.py`.
- Flags nuevos: `--camara` (o env `VISION_CAMARA`, default `cam-01`), `--sin-ws` (desactiva push WS y deja solo polling HTTP cada 10 s), `--consentimientos-ejemplo` (solo desarrollo).
- Env de fail-closed: `VISION_CONSENTIMIENTO_TTL_S` (default `120.0`; `<=0` desactiva expiración local).
- Con `--mostrar` se dibujan también los QR leídos (amarillo, con su texto). Es solo para depurar: muestra el código del trabajador aunque esté censurado.

### Censura

- Toda persona detectada se pixela, con o sin número de seguimiento.
- `--censura silueta` (por defecto): se pixela solo la silueta, y el fondo queda nítido. A cada persona censurada le toca la máscara de segmentación con mayor IoU con su recuadro (mínimo 0,3, una máscara por persona). La máscara se dilata con un kernel del 4 % de la altura del recuadro (mínimo 7 px).
- Falla cerrado: sin máscara que calce, si la segmentación falla o en un recuadro retenido, se pixela el recuadro completo con margen de 15 % (`VISION_CENSURA_MARGEN`). `--censura caja` hace siempre eso, sin cargar el modelo de segmentación.
- Solo queda nítida la persona cuyo track tiene un `TRAB:W-xxx` que está en `GET {BACKEND_URL}/api/consentimientos/vigentes?incluir_detalle=true&camara=<id>` (cada 10 s con `If-None-Match`/`304`) o en el último evento WS `tipo: "consentimiento"`. Por defecto falla cerrado si el backend nunca respondió (salvo `--consentimientos-ejemplo`); si ya respondió y se cae, mantiene su última lista para no revivir revocados y vuelve a censurar a todos tras superar `VISION_CONSENTIMIENTO_TTL_S`.
- Contra fugas: una persona censurada que se pierde sigue pixelada 1 s; una liberada vuelve a censurarse si pasan más de 3 s sin leer su QR; una revocación se aplica al instante por WS (`< 1 s`) o en el siguiente poll HTTP. Si un recuadro censurado tapa a una persona liberada, la censura gana.
- La censura se aplica sobre el mismo cuadro antes de dibujar o mostrar; no queda copia sin censura.
- Pendiente: `color_casco` (va en null), transmisión del video censurado y `ambiente`.

### Escenas para la simulación 3D (`--escenas`, contrato v1.3, propuesta)

Al ver una silla o escalera en una zona (QR `ZONA:*` leído) durante 3 s seguidos, visión toma **una foto ya censurada**, calcula la profundidad sobre esa foto y envía una escena a `POST {BACKEND_URL}/api/escenas` (`docs/ejemplos/escena.json`). A lo más una escena por zona y peligro cada 2 min. La app arma con ella la simulación de un tropiezo (ilustrativa, no predice nada).

```powershell
$env:HF_HOME = "C:\ruta\a\modelos\hf"   # donde se descargó Depth Anything V2 Small
pip install transformers==5.27.1 pillow==13.0.0
python vision/main.py --fuente 1 --escenas --escenas-carpeta C:\ruta\privada\escenas --mostrar
```

- Sin backend o sin la ruta nueva (`404`): avisa una vez por consola y reintenta con el siguiente peligro. `--sin-backend` + `--escenas-carpeta` guarda los `.json` sin enviar nada.
- La primera escena tarda ~16 s (carga el modelo) y las siguientes ~4 s en CPU; corre en un hilo aparte y el video no se frena. Si el hilo sigue ocupado, el pedido nuevo se descarta.
- Privacidad: `escena.construir` solo recibe el cuadro **ya censurado**, y la profundidad se calcula sobre él (sobre el original deja ver lentes y audífonos). Las carpetas de escenas guardadas tienen fotos del lugar: no van al repo.
- Módulo `escena.py`; pruebas en `tests/test_escena.py`. Los tiempos (3 s, 2 min) son `criterio`: ajústalos con datos de la prueba.
