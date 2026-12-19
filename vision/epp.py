"""EPP por persona (contrato v1.4, "EPP por rol"): qué prenda se ve en cada persona.

Un segundo modelo (YOLO11 entrenado con Construction-PPE, CC BY 4.0) detecta prendas y sus
faltas (`helmet` / `no_helmet`, etc.). Aquí cada caja de prenda se asigna a una sola persona y
cada prenda queda `True` (la usa), `False` (se ve que falta) o `None` (no se ve o se contradice).
Solo `False` genera alerta, así que ante la duda va `None`: una parte tapada no prueba una falta.

Las funciones son puras sobre cajas: no dependen del modelo.
"""

from __future__ import annotations

import os
from pathlib import Path

from reglas import dentro, en_tercio_superior
from detector import Deteccion, _a_detecciones, sanear

# prenda del contrato -> (clase que la muestra, clase que muestra su falta, solo en la cabeza)
PRENDAS = {
    "casco": ("helmet", "no_helmet", True),
    "chaleco": ("vest", "no_vest", False),
    "guantes": ("gloves", "no_gloves", False),
    "lentes": ("goggles", "no_goggle", True),
    "calzado": ("boots", "no_boots", False),
}
CLASES_EPP = {c for pos, neg, _ in PRENDAS.values() for c in (pos, neg)}

# Criterio (sin fuente): umbrales de confianza hasta medirlos con nuestra cámara. La falta pide más
# que la presencia porque una falta falsa genera una alerta.
CONF_PRESENTE = 0.35
CONF_FALTA = 0.50
# Criterio (sin fuente): una persona más baja que esta fracción del cuadro está "muy lejos" y no se
# puede afirmar que le falte una prenda (el contrato lo manda como null). Visto en videos de prueba:
# obreros de ~11 % del alto salían con `no_vest` aunque a esa distancia no se distingue el chaleco.
ALTURA_MIN_FALTA = 0.20


def _area(caja) -> float:
    return max(0.0, caja[2] - caja[0]) * max(0.0, caja[3] - caja[1])


def _centro(caja):
    return (caja[0] + caja[2]) / 2, (caja[1] + caja[3]) / 2


def asignar(cajas_personas, detecciones) -> list[list[Deteccion]]:
    """Para cada persona, las prendas cuyo centro cae en ella (en la cabeza si es de cabeza).

    Si una prenda cae en varias personas (se tapan entre sí), es de la más pequeña que la contiene.
    """
    por_persona: list[list[Deteccion]] = [[] for _ in cajas_personas]
    for d in detecciones:
        if d.clase not in CLASES_EPP:
            continue
        minimo = CONF_FALTA if d.clase.startswith("no_") else CONF_PRESENTE
        if d.conf < minimo:
            continue
        cabeza = any(d.clase in (pos, neg) and sola for pos, neg, sola in PRENDAS.values())
        candidatos = []
        for i, caja in enumerate(cajas_personas):
            c = _centro(d.caja)
            if (en_tercio_superior(c, caja) if cabeza else dentro(c, caja)):
                candidatos.append((_area(caja), i))
        if candidatos:
            por_persona[min(candidatos)[1]].append(d)
    return por_persona


def evaluar(detecciones_de_la_persona) -> dict[str, bool | None]:
    """`epp` de una persona con las claves del contrato."""
    clases = {d.clase for d in detecciones_de_la_persona}
    salida: dict[str, bool | None] = {}
    for prenda, (pos, neg, _) in PRENDAS.items():
        ve_pos, ve_neg = pos in clases, neg in clases
        salida[prenda] = True if ve_pos and not ve_neg else False if ve_neg and not ve_pos else None
    return salida


def epp_por_persona(cajas_personas, detecciones, alto_cuadro: float | None = None) -> list[dict[str, bool | None]]:
    """`alto_cuadro`: con él, una persona muy lejana nunca lleva `false` (solo `true` o `null`)."""
    salida = []
    for caja, ds in zip(cajas_personas, asignar(cajas_personas, detecciones)):
        r = evaluar(ds)
        if alto_cuadro and (caja[3] - caja[1]) < ALTURA_MIN_FALTA * alto_cuadro:
            r = {k: (None if v is False else v) for k, v in r.items()}
        salida.append(r)
    return salida


class DetectorEpp:
    """Modelo de prendas (sin seguimiento). Corre sobre el cuadro antes de pixelar."""

    def __init__(self, modelo: str, imgsz: int = 640, dispositivo: str = "auto"):
        import dispositivo as disp
        from ultralytics import YOLO

        ruta = Path(modelo)
        if not (ruta.is_file() or disp.es_openvino(ruta)):
            raise FileNotFoundError(f"No existe el modelo de EPP {ruta}")
        self.device, self.gpu = disp.resolver(dispositivo, ruta)
        self.imgsz = imgsz
        self.modelo = YOLO(str(ruta), task="detect")
        faltan = CLASES_EPP - set(self.modelo.names.values())
        if faltan:
            raise ValueError(f"el modelo de EPP {ruta.name} no trae las clases {sorted(faltan)}")

    def detectar(self, cuadro) -> list[Deteccion]:
        r = self.modelo.predict(cuadro, imgsz=self.imgsz, conf=CONF_PRESENTE, device=self.device,
                                verbose=False)[0]
        b = r.boxes
        if b is None or len(b) == 0:
            return []
        dets = _a_detecciones(b.xyxy.cpu().numpy(), b.cls.cpu().numpy(), b.conf.cpu().numpy(),
                              [None] * len(b), r.names)
        alto, ancho = cuadro.shape[:2]
        # Una caja con NaN se descarta (no es persona, así que `sanear` la quita).
        return [d for d in sanear(dets, ancho, alto) if d.clase in CLASES_EPP]


def modelo_por_defecto() -> str | None:
    return os.environ.get("VISION_MODELO_EPP")
