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

Con el venv de visión (Python 3.12, `vision/requirements.txt`). El modelo sale de `--modelo` o de `VISION_MODELO`; sin ninguno, el programa se detiene con un error.

```powershell
$env:VISION_MODELO = "C:\ruta\a\yolov8s-worldv2.pt"
python vision/main.py --fuente 0 --mostrar               # webcam 0, ventana con recuadros (q o Esc para salir)
python vision/main.py --fuente obra.mp4 --salida eventos.jsonl
python -m unittest discover -s vision/tests              # pruebas, sin modelo ni cámara
```

- Los pesos de CLIP se toman de `weights\clip` junto al modelo.
- Los eventos salen como JSONL por stdout (o a `--salida`); los mensajes de estado van a stderr.
- Módulos: `captura.py`, `detector.py` (YOLO-World + ByteTrack), `qr.py`, `reglas.py` (casco, chaleco, `cerca_de`, QR), `consentimientos.py`, `censura.py` y `evento.py`.

### Censura

- Toda persona detectada se pixela, con o sin número de seguimiento, con un margen de 15 % (`VISION_CENSURA_MARGEN`).
- Solo queda nítida la persona cuyo track tiene un `TRAB:W-xxx` que está en `GET {BACKEND_URL}/api/consentimientos/vigentes` (cada 10 s). Si el backend nunca respondió, se usa `docs/ejemplos/consentimientos_vigentes.json`; si ya había respondido y se cae, se mantiene su última lista.
- Contra fugas: una persona censurada que se pierde sigue pixelada 1 s; una liberada vuelve a censurarse si pasan más de 3 s sin leer su QR; una revocación se aplica en la consulta siguiente. Si un recuadro censurado tapa a una persona liberada, la censura gana.
- La censura se aplica sobre el mismo cuadro antes de dibujar o mostrar; no queda copia sin censura.
- Pendiente: `rol` y `color_casco` (van en null), transmisión del video censurado, envío al backend y `ambiente`.
