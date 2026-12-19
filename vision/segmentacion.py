"""Máscaras de personas con un modelo YOLO de segmentación (p. ej. yolo11n-seg.pt)."""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

import numpy as np

os.environ.setdefault("YOLO_AUTOINSTALL", "false")

CONF = 0.25


@dataclass
class Mascara:
    """Máscara recortada a su rectángulo: `recorte` es bool y empieza en (x, y) del cuadro."""

    x: int
    y: int
    recorte: np.ndarray
    area: int

    @classmethod
    def desde_completa(cls, mascara: np.ndarray) -> "Mascara | None":
        filas, cols = np.any(mascara, axis=1), np.any(mascara, axis=0)
        if not filas.any():
            return None
        y1, y2 = np.flatnonzero(filas)[[0, -1]]
        x1, x2 = np.flatnonzero(cols)[[0, -1]]
        recorte = np.ascontiguousarray(mascara[y1 : y2 + 1, x1 : x2 + 1], dtype=bool)
        return cls(int(x1), int(y1), recorte, int(recorte.sum()))

    def iou(self, caja) -> float:
        """IoU entre los píxeles de la máscara y el recuadro (x1, y1, x2, y2)."""
        bx1, by1, bx2, by2 = (int(round(v)) for v in caja)
        area_caja = max(0, bx2 - bx1) * max(0, by2 - by1)
        h, w = self.recorte.shape
        ix1, iy1 = max(bx1, self.x), max(by1, self.y)
        ix2, iy2 = min(bx2, self.x + w), min(by2, self.y + h)
        inter = 0
        if ix2 > ix1 and iy2 > iy1:
            inter = int(self.recorte[iy1 - self.y : iy2 - self.y, ix1 - self.x : ix2 - self.x].sum())
        union = self.area + area_caja - inter
        return inter / union if union > 0 else 0.0


class Segmentador:
    def __init__(self, modelo: str, imgsz: int = 480, dispositivo: str = "auto"):
        import dispositivo as disp
        from ultralytics import YOLO

        ruta = Path(modelo)
        if not (ruta.is_file() or disp.es_openvino(ruta)):
            raise FileNotFoundError(f"No existe el modelo de segmentación {ruta}")
        self.device, self.gpu = disp.resolver(dispositivo, ruta)
        self.imgsz = imgsz
        self.modelo = YOLO(str(ruta), task="segment")

    def mascaras(self, cuadro) -> list[Mascara]:
        r = self.modelo.predict(
            cuadro,
            classes=[0],  # person
            imgsz=self.imgsz,
            conf=CONF,
            device=self.device,
            quantize=16 if self.gpu and os.environ.get("VISION_FP16") == "1" else None,  # FP32: ver detector.py
            retina_masks=True,  # al tamaño del cuadro, con todas sus partes (no solo el contorno mayor)
            verbose=False,
        )[0]
        if r.masks is None:
            return []
        datos = r.masks.data.cpu().numpy() > 0.5
        return [m for m in (Mascara.desde_completa(d) for d in datos) if m is not None]
