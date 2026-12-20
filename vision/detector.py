"""YOLO-World con seguimiento ByteTrack (modo terreno) o sin seguimiento (modo área)."""

from __future__ import annotations

import math
import os
from dataclasses import dataclass, replace
from pathlib import Path

# Nunca instalar paquetes por cuenta propia (ultralytics lo intenta, p. ej. con `lap`).
os.environ.setdefault("YOLO_AUTOINSTALL", "false")

CLASES = ["person", "hard hat", "safety vest", "ladder", "chair", "wooden planks", "bricks", "box"]
CONF = 0.25
IOU_MISMA = 0.3  # una caja seguida y una cruda son la misma detección si su IoU supera esto


@dataclass
class Deteccion:
    clase: str
    caja: tuple[float, float, float, float]  # x1, y1, x2, y2 en píxeles
    conf: float
    track: int | None = None


def iou(a, b) -> float:
    ix = max(0.0, min(a[2], b[2]) - max(a[0], b[0]))
    iy = max(0.0, min(a[3], b[3]) - max(a[1], b[1]))
    inter = ix * iy
    union = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
    return inter / union if union > 0 else 0.0


def fusionar(crudas: list[Deteccion], seguidas: list[Deteccion]) -> list[Deteccion]:
    """Une las detecciones del modelo con las que devolvió ByteTrack.

    ByteTrack saca del resultado lo que aún no confirma (por ejemplo, una persona que
    recién aparece). Para la censura toda persona cuenta, así que cada detección cruda
    se conserva: si calza con una seguida de la misma clase toma su `track` (uno a uno,
    por mayor IoU) y, si no, queda con `track=None`.
    """
    pares = sorted(
        ((iou(c.caja, s.caja), i, j) for i, c in enumerate(crudas) for j, s in enumerate(seguidas) if c.clase == s.clase),
        reverse=True,
    )
    track_de = {}
    usadas = set()
    for valor, i, j in pares:
        if valor < IOU_MISMA:
            break
        if i in track_de or j in usadas:
            continue
        track_de[i] = seguidas[j].track
        usadas.add(j)
    salida = [replace(c, track=track_de.get(i)) for i, c in enumerate(crudas)]
    salida += [s for j, s in enumerate(seguidas) if j not in usadas]
    return salida


def sanear(detecciones: list[Deteccion], ancho: int, alto: int) -> list[Deteccion]:
    """Cajas con NaN o infinito (se vio una en GPU). Falla cerrado: una persona así pasa a ser
    el cuadro completo, que se pixela entero; cualquier otra clase se descarta."""
    salida = []
    for d in detecciones:
        if all(math.isfinite(v) for v in d.caja):
            salida.append(d)
        elif d.clase == "person":
            salida.append(replace(d, caja=(0.0, 0.0, float(ancho), float(alto)), track=None))
    return salida


def _sin_lap() -> None:
    """Si `lap` no está instalado, ByteTrack usa el solver en NumPy de ultralytics."""
    from ultralytics.trackers.utils import matching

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
    from ultralytics.utils import SETTINGS

    pesos = modelo.parent / "weights"
    if (pesos / "clip").is_dir():
        dict.update(SETTINGS, {"weights_dir": str(pesos)})


def _a_detecciones(xyxy, clases, confs, ids, nombres) -> list[Deteccion]:
    return [
        Deteccion(
            clase=nombres[int(c)],
            caja=tuple(float(v) for v in caja),
            conf=float(cf),
            track=None if t is None else int(t),
        )
        for caja, c, cf, t in zip(xyxy, clases, confs, ids)
    ]


def clases_que_faltan(nombres, clases) -> list[str]:
    """Clases pedidas que el modelo no conoce (un OpenVINO trae fijas las de su exportación)."""
    conocidas = set(nombres.values() if isinstance(nombres, dict) else nombres)
    return [c for c in clases if c not in conocidas]


class Detector:
    def __init__(self, modelo: str, imgsz: int = 640, dispositivo: str = "auto", clases=None, seguir: bool = True):
        """`clases`: las de YOLO-World (por defecto CLASES). `seguir=False`: sin ByteTrack ni tracks (modo área)."""
        import dispositivo as disp
        from ultralytics import YOLO, YOLOWorld

        ruta = Path(modelo)
        openvino = disp.es_openvino(ruta)
        if not (ruta.is_file() or openvino):
            raise FileNotFoundError(f"No existe el modelo {ruta}")
        _sin_lap()
        self.device, self.gpu = disp.resolver(dispositivo, ruta)
        # FP32 por defecto: en una GTX 1650 FP16 dio NaN en 131 de 222 cajas y fue más lento (90 ms
        # contra 28 ms por cuadro). VISION_FP16=1 lo activa en GPUs donde sí sirva.
        self.fp16 = self.gpu and os.environ.get("VISION_FP16") == "1"
        if self.device == "cpu" and not openvino:
            import torch

            # PyTorch parte con la mitad de los hilos lógicos; con todos la detección baja ~10 %.
            torch.set_num_threads(max(1, os.cpu_count() or 1))
        self.imgsz = imgsz
        self.clases = list(clases or CLASES)
        self.seguir = seguir
        if openvino:
            # Las clases ya van fijas en la exportación (set_classes antes de exportar).
            self.modelo = YOLO(str(ruta), task="detect")
            faltan = clases_que_faltan(self.modelo.names, self.clases)
            if faltan:
                raise ValueError(f"el modelo OpenVINO {ruta.name} no trae las clases {faltan}: expórtalo con "
                                 "set_classes de esas clases (ver vision/README.md) o usa el .pt")
        else:
            _pesos_clip_locales(ruta)
            self.modelo = YOLOWorld(str(ruta))
            self.modelo.set_classes(self.clases)
        self._crudas: list[Deteccion] = []
        # Se registra antes que el callback del tracker, así ve las cajas antes de que las filtre.
        self.modelo.add_callback("on_predict_postprocess_end", self._guardar_crudas)

    def _guardar_crudas(self, predictor) -> None:
        r = predictor.results[0]
        b = r.boxes
        if b is None or len(b) == 0:
            self._crudas = []
            return
        self._crudas = _a_detecciones(
            b.xyxy.cpu().numpy(), b.cls.cpu().numpy(), b.conf.cpu().numpy(), [None] * len(b), r.names
        )

    def detectar(self, cuadro) -> list[Deteccion]:
        self._crudas = []
        if not self.seguir:
            r = self.modelo.predict(cuadro, imgsz=self.imgsz, conf=CONF, device=self.device,
                                    quantize=16 if self.fp16 else None, verbose=False)[0]
            b = r.boxes
            detecciones = [] if b is None or len(b) == 0 else _a_detecciones(
                b.xyxy.cpu().numpy(), b.cls.cpu().numpy(), b.conf.cpu().numpy(), [None] * len(b), r.names)
            alto, ancho = cuadro.shape[:2]
            return sanear(detecciones, ancho, alto)
        r = self.modelo.track(
            cuadro,
            persist=True,
            tracker="bytetrack.yaml",
            imgsz=self.imgsz,
            conf=CONF,
            device=self.device,
            quantize=16 if self.fp16 else None,
            verbose=False,
        )[0]
        cajas = r.boxes
        seguidas = []
        if cajas is not None and len(cajas) > 0 and cajas.id is not None:
            seguidas = _a_detecciones(
                cajas.xyxy.cpu().numpy(),
                cajas.cls.cpu().numpy(),
                cajas.conf.cpu().numpy(),
                cajas.id.cpu().numpy(),
                r.names,
            )
        alto, ancho = cuadro.shape[:2]
        return sanear(fusionar(self._crudas, seguidas), ancho, alto)
