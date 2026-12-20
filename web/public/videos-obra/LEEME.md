# Videos de obra

Aquí están los MP4 de la vista «Videos de obra» (Obra desde arriba). Son clips de [Mixkit](https://mixkit.co) (licencia gratuita de Mixkit) **ya censurados**: las caras van pixeladas dentro del video con `scripts/censurar_videos_obra.py`, a partir de las mismas cajas de la detección, y recomprimidos (H.264, sin audio). Es la única excepción a `*.mp4` en `.gitignore`; no agregar aquí videos sin censurar.

| Archivo | Cámara |
|---|---|
| `obreros-conversacion-23224.mp4` | CAM 01 · Acceso |
| `obreros-excavadora-26463.mp4` | CAM 02 · Excavación |
| `obreros-descanso-32296.mp4` | CAM 03 · Estructura |
| `excavadora-camion-49192.mp4` | CAM 04 · Vista de arriba |

Para servirlos desde otro lugar, define `VITE_VIDEOS_OBRA_URL` con la carpeta que los contiene.
La detección de cada clip está en `src/videosObra/detecciones/` (solo cajas, sin imágenes).
