# Visión · agente de terreno y vista de arriba

Webcam 2K por USB → YOLO-World + ByteTrack + lectura de QR → censura en el notebook → evento JSON al backend (`--modo terreno`, por defecto).
Con `--modo area`, una cámara alta o un video de la obra solo cuenta personas, maquinaria y peligros por zona, sin identificar a nadie (evento `area`, ver abajo).

- Entrada: webcam a 1280x720, 30 cuadros por segundo, **o un archivo de video** (`--fuente obra.mp4`) con el mismo código; el evento lleva `fuente`.
- Clases: `person`, `hard hat`, `safety vest`, `ladder`, `chair` (la silla es el "objeto peligroso" de la demo), `wooden planks`, `bricks`, `box` (3 o más en el suelo = `material_desordenado`).
- Rol de cada persona: sale de su QR (`TRAB:W-001`), no de la apariencia. `color_casco` es solo una pista.
- Salida: `POST {BACKEND_URL}/api/eventos` con el formato de `docs/ejemplos/observacion.json`.
- Cadencia: un evento cuando la escena cambia (como máximo uno por segundo) y, si no cambia, uno cada 3 s para avisar que la cámara sigue mirando. El cambio de `track` o del orden de las personas no cuenta como cambio. El backend decide si es una alerta nueva: mientras la misma situación siga a la vista, no la repite.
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
python vision/main.py --fuente 0 --zona Z-B --mostrar           # zona inicial hasta que se lea un QR ZONA:*
python vision/main.py --fuente 0 --video-puerto                 # video censurado en http://127.0.0.1:8081/video
python vision/main.py --modo area --fuente obra.mp4 --zonas vision/zonas_ejemplo.json   # vista de arriba
python vision/main.py --fuente 0 --empresa EMP-01                # X-Empresa en toda petición (también VISION_EMPRESA)
python vision/main.py --fuente obra.mp4 --salida eventos.jsonl
python -m unittest discover -s vision/tests              # pruebas, sin modelos ni cámara
```

- Los pesos de CLIP se toman de `weights\clip` junto al modelo.
- Los eventos salen como JSONL por stdout (o a `--salida`); los mensajes de estado van a stderr.
- Módulos: `captura.py`, `detector.py` (YOLO-World + ByteTrack), `qr.py` (incluye `PELIGRO:*` y `MAQ:*`), `qr_cliente.py` (`ClienteQR` + `EscuchaConsentimientosWS`), `reglas.py` (casco, chaleco, `cerca_de`, QR, `rol` de vigentes), `consentimientos.py` (polling `If-None-Match`/`304`, `incluir_detalle=true`, `X-Camara`, TTL fail-closed y push WS), `enviador.py` (`POST /api/eventos`), `segmentacion.py`, `censura.py`, `evento.py`, `video.py` (MJPEG censurado), `video_falso.py` (video sintético sin modelos), `area.py` (modo área) y `empresa.py` (`X-Empresa`).
- Flags nuevos: `--camara` (o env `VISION_CAMARA`, default `cam-01`), `--sin-ws` (desactiva push WS y deja solo polling HTTP cada 10 s), `--consentimientos-ejemplo` (solo desarrollo).
- Env de fail-closed: `VISION_CONSENTIMIENTO_TTL_S` (default `120.0`; `<=0` desactiva expiración local).
- Con `--mostrar` se dibujan también los QR leídos (amarillo, con su texto). Es solo para depurar: muestra el código del trabajador aunque esté censurado.

### Censura

- Toda persona detectada se pixela, con o sin número de seguimiento.
- `--censura silueta` (por defecto): se pixela solo la silueta, y el fondo queda nítido. A cada persona censurada le toca la máscara de segmentación con mayor IoU con su recuadro (mínimo 0,3, una máscara por persona). La máscara se dilata con un kernel del 4 % de la altura del recuadro (mínimo 7 px).
- La segmentación corre siempre (según `--seg-cada`), aunque YOLO-World no haya visto a nadie: toda silueta que no calce con una persona liberada se pixela y suma a "censuradas". Así una persona que solo ve el segmentador también sale censurada.
- Falla cerrado: sin máscara que calce, si la segmentación falla o en un recuadro retenido, se pixela el recuadro completo con margen de 15 % (`VISION_CENSURA_MARGEN`). `--censura caja` hace siempre eso, sin cargar el modelo de segmentación.
- Solo queda nítida la persona cuyo track tiene un `TRAB:W-xxx` que está en `GET {BACKEND_URL}/api/consentimientos/vigentes?incluir_detalle=true&camara=<id>` (cada 10 s con `If-None-Match`/`304`) o en el último evento WS `tipo: "consentimiento"`. Por defecto falla cerrado si el backend nunca respondió (salvo `--consentimientos-ejemplo`); si ya respondió y se cae, mantiene su última lista para no revivir revocados y vuelve a censurar a todos tras superar `VISION_CONSENTIMIENTO_TTL_S`.
- Contra fugas: una persona censurada que se pierde sigue pixelada 1 s; una liberada vuelve a censurarse si pasan más de 3 s sin leer su QR; una revocación se aplica al instante por WS (`< 1 s`) o en el siguiente poll HTTP. Si un recuadro censurado tapa a una persona liberada, la censura gana.
- La censura se aplica sobre el mismo cuadro antes de dibujar o mostrar; no queda copia sin censura.
- Pendiente: `color_casco` (va en null) y `ambiente`.

### EPP por persona (`--modelo-epp`, contrato v1.4)

Un segundo modelo (YOLO11 entrenado con Construction-PPE, CC BY 4.0; `VISION_MODELO_EPP` o `--modelo-epp ruta/best.pt`) detecta casco, chaleco, guantes, lentes y calzado, y sus faltas (`no_helmet`, etc.). Cada persona lleva `epp` con `true` (la usa), `false` (se ve que falta) o `null` (no se ve o se contradice); solo `false` alerta en el backend. `casco` y `chaleco` repiten `epp` cuando el modelo los ve; si no, queda la detección de YOLO-World. Sin `--modelo-epp` el evento sale como en v1.3. Se detecta sobre el cuadro sin pixelar y, si el modelo falla, ese cuadro sale sin `epp` (la censura no depende de él). Los umbrales (presente 0,35; falta 0,50) son criterio hasta medirlos con nuestra cámara. Una persona más baja que el 20 % del cuadro (criterio) nunca lleva `false`: a esa distancia no se distingue el chaleco, y en videos de prueba salía `no_vest` en obreros lejanos; en 6 fotos de validación corrió a unos 25 ms por cuadro en la GTX 1650.

```powershell
python vision/main.py --fuente obra.mp4 --modelo-epp C:\ruta\best.pt --mostrar
```

### Video censurado para «En vivo» (`--video-puerto`)

Para la pantalla En vivo de la app (`web/src/CensoredCamera.jsx`, ver `web/CAMARA_Y_ESCENARIOS.md`). Apagado por defecto: sin `--video-puerto` no se abre ningún puerto.

```powershell
python vision/main.py --fuente 0 --dispositivo intel:gpu --video-puerto          # 8081; o --video-puerto 8090
# En otra consola, la app web (proxy de Vite):
$env:GREMTECH_CENSORED_STREAM_URL = 'http://127.0.0.1:8081/video'
```

- **URL para `GREMTECH_CENSORED_STREAM_URL`: `http://127.0.0.1:8081/video`** (con otro `--video-puerto`, ese número). Para probar sin la app: `http://127.0.0.1:8081/` muestra una página con `<img src="/video">`.
- `GET /video`: `multipart/x-mixed-replace; boundary=gremtechcuadro`, una parte por cuadro con `Content-Type: image/jpeg`, `Content-Length` y `X-Ts` (hora de captura del cuadro, ISO 8601 con milisegundos y zona de Chile, como el `ts` de los eventos; sirve para medir la latencia). JPEG de calidad 75.
- Escucha solo en 127.0.0.1 y responde solo a un `Host` local (`127.0.0.1`, `localhost` o `[::1]`); 403 si no. Máximo 15 fps y 3 clientes (el cuarto recibe 503 con `Retry-After`). Si nadie mira, no se codifica nada.
- Sale solo el cuadro ya censurado, copiado antes de dibujar: nunca recuadros, texto de QR, códigos de trabajador ni números de track, aunque se use `--mostrar`. Los QR leídos en el cuadro también salen pixelados en el video. Un QR que no se alcanzó a leer no se tapa.
- Con `--seg-cada` mayor a 1, un cuadro con silueta reutilizada no sale (misma regla que las escenas): la app sigue mostrando el último cuadro con silueta nueva.
- Fallo cerrado: si el proceso de un cuadro lanza una excepción (detección, censura, pixelado o el JPEG), ese cuadro se descarta y el video se suspende. No sale ese cuadro, ni uno sin censura, ni el que se estaba codificando, hasta que otro cuadro se procese bien. El agente sigue corriendo y avisa por stderr (con el detalle la primera vez y después cada 5 s). Si la censura no se recupera, la app pasa a «Desconectada» a los 10 s.
- El bucle de visión solo copia el cuadro (~0,2 ms en promedio, etapa `video` de `--metricas`). Un hilo hace el JPEG y cada cliente tiene su hilo. Un cliente lento se salta cuadros y nunca frena la visión; uno que no lee en 10 s se corta.
- Medido en este notebook (webcam 1280x720, `--dispositivo intel:gpu`): 15 fps en el cliente, directo y a través del proxy `/camera-stream` de Vite, con ~75 ms de la captura al cliente (p95 ~85 ms). Cada JPEG pesa ~60 KB.

#### Video falso, sin modelos ni cámara (para desarrollar la app)

```powershell
python vision/video_falso.py                  # http://127.0.0.1:8081/video (página de prueba en http://127.0.0.1:8081/)
python vision/video_falso.py --puerto 8090    # si 8081 está ocupado
```

- Solo usa la librería estándar de Python: sirve sin el venv de visión, sin OpenCV, numpy ni Pillow.
- Entrega los JPEG sintéticos de `docs/ejemplos/video_falso/` a 10 fps, con el mismo servidor de `video.py`: mismo `multipart/x-mixed-replace`, mismos encabezados (`X-Ts` incluido), solo en 127.0.0.1, solo a un `Host` local y máximo 3 clientes. Para la app es lo mismo que el video real: `GREMTECH_CENSORED_STREAM_URL = 'http://127.0.0.1:8081/video'`.
- Los cuadros son una obra dibujada (silla, bloques, grúa) con bloques pixelados que imitan personas censuradas. No hay fotos ni personas reales. Son 10 cuadros de 640x480, unos 300 KB en total.
- Cada cuadro trae en grande una décima de segundo (`.0` a `.9`) y se entrega el de la décima actual del reloj: si el número cambia, el video avanza. La hora completa de cada cuadro va en `X-Ts`.
- Para regenerarlos (este script sí usa OpenCV y numpy): `python docs/generar_video_falso.py`.
- No correr junto al agente con `--video-puerto` en el mismo puerto.

### Vista de arriba (`--modo area`, contrato v1.4, sección 1c, propuesta)

Una cámara alta (un celular en altura o una cámara IP: `--fuente http://...` o `rtsp://...`, que se lee como la webcam, siempre el cuadro más reciente) o un video de la obra (`--fuente obra.mp4`). Cada 2 s envía `POST /api/eventos` con `tipo: "area"` y exactamente las claves de `docs/ejemplos/area.json`.

```powershell
python vision/main.py --modo area --fuente obra.mp4 --zonas zonas.json --marcar-zonas   # 1) marcar las zonas
python vision/main.py --modo area --fuente obra.mp4 --zonas zonas.json --camara cam-area --mostrar
```

- **Zonas:** polígonos en un JSON (`--zonas`), en píxeles del cuadro procesado (el de la fuente reducido a 1280 de ancho como máximo). Formato: `{"ancho": 1280, "alto": 720, "zonas": [{"zona": "Z-A", "puntos": [[x, y], ...]}]}` (ver `vision/zonas_ejemplo.json`). También sirve una lista suelta de `{zona, puntos}`. Si el archivo dice `ancho` y `alto` y el cuadro es de otro tamaño, los puntos se escalan. Un nombre que no sea `Z-x`, menos de 3 puntos o una zona repetida detienen el programa con el detalle.
- **`--marcar-zonas`:** abre el primer cuadro (con las personas ya pixeladas) y guarda lo marcado en `--zonas`, reemplazando el archivo si existía.
  - Clic izquierdo pone un punto. Clic derecho o Retroceso lo quita (sin puntos, reabre la última zona).
  - Enter cierra el polígono como la siguiente zona libre (Z-A, Z-B, ...). Una letra o un dígito lo cierra como `Z-<letra>`.
  - Esc guarda y sale. Cerrar la ventana sale sin guardar.
- **Por zona:** cuenta lo que tiene el pie de su recuadro (centro del borde inferior) dentro del polígono; si dos polígonos se tocan, cuenta en ambos.
  - `personas`.
  - `maquinaria` por tipo: YOLO-World con `forklift`→`montacargas`, `excavator`→`excavadora`, `truck`→`camion` y `crane`→`grua`. Solo salen los tipos vistos.
  - `peligros`: los mismos códigos y la misma regla del modo terreno (`escalera`, `silla`, y `material_desordenado` con 3 o más de `wooden planks`, `bricks` o `box` en la zona).
  - `altura_persona_px`: mediana del alto de los recuadros de persona.
  - `detalle_suficiente`: `false` si esa mediana es menor que `ALTURA_MIN_PX` = 40 px (criterio del contrato: desde ahí no se puede juzgar el EPP y el agente de área pide inspección). En una zona sin personas, `altura_persona_px` y `detalle_suficiente` van en `null`.
- **Los 2 s se resumen así:** mediana baja de los conteos de los cuadros (un cuadro suelto no cuenta), peligros vistos en al menos la mitad de los cuadros y mediana de todas las alturas.
- **Privacidad:** no identifica a nadie, no lee QR, no usa ByteTrack ni manda tracks, y no consulta consentimientos. Con `--mostrar` o `--video-puerto`, toda persona detectada sale pixelada con su recuadro completo y 15 % de margen, sin excepción (fallo cerrado). Si el proceso de un cuadro falla, se descarta y el video se suspende como en el modo terreno. Una persona que el detector no ve no se pixela: desde muy alto conviene subir `--imgsz`.
- **Modelo:** `--modelo` necesita las clases de área. Un `.pt` las recibe solo. Un OpenVINO trae fijas las de su exportación: el de terreno no sirve (el programa se detiene diciendo qué clases faltan) y hay que exportar otro con `area.CLASES_AREA` (abajo, en Rendimiento).
- **Fuera del modo área:** `--escenas`, `--zona` y `--escenas-carpeta` no aplican en este modo (error si se usan). `--modelo-seg`, `--censura` y las opciones de QR se ignoran.
- Medido con la webcam y el modelo OpenVINO de área en `intel:gpu`: ~28 fps (detección ~35 ms), con el video a 15 fps.

### Multiempresa (`--empresa`, contrato v1.4, sección 0, propuesta)

- `--empresa EMP-01` (o `VISION_EMPRESA`), en los dos modos: va como cabecera `X-Empresa` en toda petición de visión al backend (eventos, consentimientos, consultas QR y escenas). El WS además la lleva en la consulta (`/ws/obra?...&empresa=EMP-01`).
- Formato `EMP-NN`; se acepta en minúsculas (`emp-01` → `EMP-01`) y cualquier otro valor detiene el programa.
- Sin empresa no se manda la cabecera y el backend usa su empresa por defecto (transición de v1.3).

### Backend de prueba y métricas

- `python vision/backend_falso.py` (127.0.0.1:8080, `--puerto`): sirve consentimientos y restricciones de ejemplo, responde `GET /api/qr/consultar?codigo=` y `POST /api/qr/consultar-lote` (consulta fail-closed sobre los ejemplos), valida los `POST /api/eventos` contra `observacion.json`, o contra `area.json` si traen `tipo: "area"` (claves exactas, tipos de maquinaria y códigos de peligro; 400 con detalle), e imprime un resumen por evento. Imprime `X-Empresa` cuando cambia y la agrega al final del resumen de cada evento y escena (`empresa=EMP-01`). Solo para desarrollo. También recibe escenas (contrato v1.3): `POST /api/escenas` (valida contra `escena.json`, exige `zona` y `silla` o `escalera`; `201 {"id": "E-0001"}`), `GET /api/escenas?zona=&estado=` (lista sin imágenes), `GET /api/escenas/{id}` y `PATCH /api/escenas/{id}` (`estado`: `abierta`, `despejada` o `falso_positivo`); las guarda en memoria y su resumen no imprime la imagen. Cuerpo máximo 5 MB. Con `--sin-backend` el agente no envía nada; con `--consentimientos-ejemplo` usa el ejemplo si el backend nunca responde.
- `--metricas archivo.csv`: una fila por cuadro con `ts`, `fps`, ms por etapa (captura, detección, segmentación, QR, censura, video, dibujo, envío), personas, censuradas y liberadas; sin imágenes ni códigos de trabajador. Al cerrar imprime el promedio y el p95 por etapa. Una etapa que no corre en ese cuadro cuenta 0 ms. `--duracion S` termina solo, para medir.

### Rendimiento: OpenVINO y reutilización entre cuadros

- `--modelo` y `--modelo-seg` aceptan un `.pt` o una carpeta OpenVINO (`*_openvino_model`). Con OpenVINO el seguimiento ByteTrack es el mismo.
- `--dispositivo auto|cpu|intel:gpu`: `auto` usa CUDA con `.pt` si hay, y la GPU Intel con OpenVINO si OpenVINO la ve; si no, la CPU. `intel:gpu` exige un modelo OpenVINO y falla si no hay GPU.
- Exportar (una vez, a la carpeta de modelos, fuera del repo; requiere `pip install openvino`). Las clases de YOLO-World se fijan antes de exportar:

```python
from pathlib import Path
from ultralytics import YOLO, YOLOWorld
import detector                       # vision/detector.py
pesos = Path(r"C:\ruta\a\yolov8s-worldv2.pt")
detector._pesos_clip_locales(pesos)   # CLIP desde weights\clip, junto al modelo
m = YOLOWorld(str(pesos)); m.set_classes(detector.CLASES); m.export(format="openvino", imgsz=640)
YOLO(r"C:\ruta\a\yolo11n-seg.pt").export(format="openvino", imgsz=480)
# Modo área: desde una COPIA del .pt (p. ej. yolov8s-worldv2-area.pt), para no pisar la carpeta del de terreno.
import area                           # vision/area.py
area_pt = Path(r"C:\ruta\a\yolov8s-worldv2-area.pt")
detector._pesos_clip_locales(area_pt)
m = YOLOWorld(str(area_pt)); m.set_classes(area.CLASES_AREA); m.export(format="openvino", imgsz=640)
```

- `--seg-cada N`: segmenta cada N cuadros. Entre medio se reutilizan las siluetas anteriores solo si su IoU con el recuadro actual de la persona supera 0,3; si no, esa persona sale con el recuadro completo. La censura nunca se salta. Las siluetas viejas sin persona se pixelan igual, pero no suman a "censuradas".
- `--qr-cada N`: lee los QR cada N cuadros. En los cuadros intermedios no se renueva ningún QR (solo se redibujan los anteriores), así que la liberación sigue venciendo a los 3 s sin leer el QR; con N=2 y 10 fps no cambia nada, con N muy grande la persona se re-censura entre lecturas.
- Medido en el notebook (i7-1355U, Iris Xe), silueta, webcam 1280x720, 30 s cada una:

| Configuración | fps | p95 por cuadro | detección ms (prom/p95) | segmentación | QR | censura |
|---|---|---|---|---|---|---|
| `.pt`, CPU | 3,8 | 309 ms | 123/142 | 58/68 | 66/93 | 16/21 |
| OpenVINO, CPU | 4,1 | 280 ms | 135/151 | 72/87 | 37/46 | 8/10 |
| OpenVINO, `intel:gpu` | 9,3 | 116 ms | 30/29 | 40/45 | 34/37 | 9/12 |
| OpenVINO, `intel:gpu`, `--seg-cada 2 --qr-cada 2` | 11,6 | 148 ms | 30/36 | 26/62 | 20/43 | 14/28 |

### Escenas para la simulación 3D (`--escenas`, contrato v1.3, propuesta)

Al ver una silla o escalera en una zona (QR `ZONA:*` leído, o la de `--zona`) durante 3 s seguidos, visión toma **una foto ya censurada**, calcula la profundidad sobre esa foto y envía una escena a `POST {BACKEND_URL}/api/escenas` (`docs/ejemplos/escena.json`). A lo más una escena por zona y peligro cada 2 min. La app arma con ella la simulación de un tropiezo (ilustrativa, no predice nada).

```powershell
$env:HF_HOME = "C:\ruta\a\modelos\hf"   # donde se descargó Depth Anything V2 Small
pip install transformers==5.27.1 pillow==13.0.0
python vision/main.py --fuente 1 --escenas --escenas-carpeta C:\ruta\privada\escenas --mostrar
```

- Sin backend o sin la ruta nueva (`404`): avisa una vez por consola y reintenta con el siguiente peligro. `--sin-backend` + `--escenas-carpeta` guarda los `.json` sin enviar nada.
- La primera escena tarda ~16 s (carga el modelo) y las siguientes ~4 s en CPU; corre en un hilo aparte y el video no se frena. Si el hilo sigue ocupado, el pedido nuevo se descarta.
- Privacidad: `escena.construir` solo recibe el cuadro **ya censurado**, y la profundidad se calcula sobre él (sobre el original deja ver lentes y audífonos). Las carpetas de escenas guardadas tienen fotos del lugar: no van al repo.
- Un peligro cuenta para disparar y para la escena solo con confianza 0,4 o más (`CONF_ESCENA`, criterio; los eventos `observacion` no cambian). La escena solo lleva los peligros que la dispararon y que el cuadro capturado trae: si ese cuadro ya no los trae, se reintenta hasta 2 s y luego se descarta sin gastar la espera de 2 min. Nunca se envía ni se guarda una escena con `peligros` vacío (el backend falso responde 400).
- `--zona Z-B` fija la zona inicial (se valida con el mismo formato de los QR `ZONA:*`) y las escenas pueden usarla; en cuanto se lee un QR `ZONA:*`, ese manda. Con `--mostrar` la ventana dice "zona Z-B (inicial)" hasta entonces.
- Con `--seg-cada` mayor que 1, la escena solo se captura en un cuadro con silueta nueva o con recuadros completos (no con siluetas de cuadros anteriores); si no, espera al cuadro siguiente.
- Módulo `escena.py`; pruebas en `tests/test_escena.py`. Los tiempos (3 s, 2 min) son `criterio`: ajústalos con datos de la prueba.

## Vista de altura precalculada (demo)
Analizar un video en bucle en vivo ocupa la GPU y el procesador que necesita la cámara del casco. Con `altura_precalculada.py` el clip se analiza **una vez** y luego solo se reproduce:
```
python vision/altura_precalculada.py generar --fuente clip.mp4 --zonas zonas.json --modelo yolov8s-worldv2-area.pt --salida carpeta [--desde 9 --hasta 20]
python vision/altura_precalculada.py decorar --carpeta carpeta      # redibuja los trazos, sin modelo ni GPU
python vision/altura_precalculada.py reproducir --carpeta carpeta --empresa EMP-01      # BACKEND_URL y GREMTECH_CLAVE_ACCESO como siempre
```
`generar` corre el detector del modo área, pixela a toda persona con su recuadro completo (fallo cerrado) y guarda los cuadros ya censurados a 10 fps más un resumen por zona cada `area.INTERVALO_S`. `reproducir` no carga modelos: sube esos cuadros (`--video-remoto altura`) y manda los mismos eventos `area` al ritmo del video, en bucle; el agente de área del backend los lee igual que en vivo. Es un video grabado y la web lo declara así.

### Trazos sobre el video (`superposicion.py`)
Los dos videos publicados llevan dibujado lo que el análisis ve, sobre la copia **ya censurada**: esquinas y tinte en cada persona con su EPP (`Sin casco`, `EPP completo`), objetos peligrosos con su etiqueta, una línea guía de la persona al peligro cercano (el peligro sigue marcado 2 s aunque el detector falle un cuadro) y, en la vista de arriba, polígonos de zona teñidos según lo que concluye el agente de área, con una llamada que dice la razón (`Aglomeración · Sin detalle de EPP → pide inspección`). Las etiquetas son genéricas: nunca el número de seguimiento, el código del trabajador, el texto de un QR ni el rol; una persona liberada se ve igual que una censurada (`tests/test_superposicion.py`, `tests/test_video.py`). `VISION_SIN_TRAZOS=1` los apaga en el casco. Cuesta unos 10 ms por cuadro a 1440x1080. Las zonas son fijas: el clip de altura debe tener la cámara quieta (por eso `--desde`).

