"""YOLO-World con seguimiento ByteTrack."""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

# Nunca instalar paquetes por cuenta propia (ultralytics lo intenta, p. ej. con `lap`).
os.environ.setdefault("YOLO_AUTOINSTALL", "false")

import torch  # noqa: E402
from ultralytics import YOLOWorld  # noqa: E402
from ultralytics.trackers.utils import matching  # noqa: E402
from ultralytics.utils import SETTINGS  # noqa: E402

CLASES = ["person", "hard hat", "safety vest", "ladder", "chair", "wooden planks", "bricks", "box"]
CONF = 0.25


@dataclass
class Deteccion:
    clase: str
    caja: tuple[float, float, float, float]  # x1, y1, x2, y2 en píxeles
    conf: float
    track: int | None = None


def _sin_lap() -> None:
    """Si `lap` no está instalado, ByteTrack usa el solver en NumPy de ultralytics."""
    try:
        import lap  # noqa: F401
    except ImportError:
        original = matching.linear_assignment

        def asignar(cost_matrix, thresh, use_lap=True):
            return original(cost_matrix, thresh, use_lap=False)

        matching.linear_assignment = asignar


def _pesos_clip_locales(modelo: Path) -> None:
    """Usa los pesos de CLIP que están junto al modelo (`<carpeta>/weights/clip`).

    `weights_dir` de ultralytics puede ser relativo al directorio actual, y entonces
    bajaría CLIP (350 MB) dentro del repo. Se cambia solo en memoria, sin tocar
    el archivo de configuración del usuario.
    """
    pesos = modelo.parent / "weights"
    if (pesos / "clip").is_dir():
        dict.update(SETTINGS, {"weights_dir": str(pesos)})


class Detector:
    def __init__(self, modelo: str, imgsz: int = 640):
        ruta = Path(modelo)
        if not ruta.is_file():
            raise FileNotFoundError(f"No existe el modelo {ruta}")
        _sin_lap()
        _pesos_clip_locales(ruta)

        self.gpu = torch.cuda.is_available()
        self.device = "cuda:0" if self.gpu else "cpu"
        self.imgsz = imgsz
        self.modelo = YOLOWorld(str(ruta))
        self.modelo.set_classes(CLASES)

    def detectar(self, cuadro) -> list[Deteccion]:
        r = self.modelo.track(
            cuadro,
            persist=True,
            tracker="bytetrack.yaml",
            imgsz=self.imgsz,
            conf=CONF,
            device=self.device,
            quantize=16 if self.gpu else None,  # FP16 en GPU; en CPU siempre FP32
            verbose=False,
        )[0]
        cajas = r.boxes
        if cajas is None or len(cajas) == 0:
            return []
        xyxy = cajas.xyxy.cpu().numpy()
        clases = cajas.cls.cpu().numpy().astype(int)
        confs = cajas.conf.cpu().numpy()
        ids = cajas.id.cpu().numpy().astype(int) if cajas.id is not None else [None] * len(cajas)
        return [
            Deteccion(
                clase=r.names[c],
                caja=tuple(float(v) for v in caja),
                conf=float(cf),
                track=None if t is None else int(t),
            )
            for caja, c, cf, t in zip(xyxy, clases, confs, ids)
        ]
