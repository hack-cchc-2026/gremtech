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

Con el venv de visión (Python 3.12, `vision/requirements.txt`):

```powershell
python vision/main.py --fuente 0 --mostrar               # webcam 0, ventana con recuadros (q o Esc para salir)
python vision/main.py --fuente obra.mp4 --salida eventos.jsonl
python -m unittest discover -s vision/tests              # pruebas, sin modelo ni cámara
```

- `--modelo`: por defecto `VISION_MODELO` o `raw_gremtech\modelos\yolov8s-worldv2.pt`. Los pesos de CLIP se toman de `weights\clip` junto al modelo.
- Los eventos salen como JSONL por stdout (o a `--salida`); los mensajes de estado van a stderr.
- Módulos: `captura.py`, `detector.py` (YOLO-World + ByteTrack), `qr.py`, `reglas.py` (casco, chaleco, `cerca_de`, QR) y `evento.py`.
- Pendiente: `rol`, `consentimiento` y `color_casco` (van en null o false), censura, envío al backend y `ambiente`.
