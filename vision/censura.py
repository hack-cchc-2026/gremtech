"""Censura: toda persona se pixela salvo la que tiene un TRAB:W-xxx con consentimiento vigente.

Reglas contra fugas:
- Una persona sin número de seguimiento se pixela siempre.
- Si una persona censurada deja de detectarse, su último recuadro se sigue pixelando 1 s.
- Una persona liberada vuelve a censurarse si pasan más de 3 s sin volver a leer su QR.
- Si el consentimiento se revoca, se censura en cuanto la consulta trae la lista nueva.
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field

import cv2

MARGEN = float(os.environ.get("VISION_CENSURA_MARGEN") or 0.15)
RETENCION_S = 1.0
VIGENCIA_QR_S = 3.0
BLOQUES = 12  # cuadros del pixelado a lo largo del lado mayor del recuadro


def con_margen(caja, margen: float):
    x1, y1, x2, y2 = caja
    mx, my = (x2 - x1) * margen, (y2 - y1) * margen
    return x1 - mx, y1 - my, x2 + mx, y2 + my


@dataclass
class Decision:
    cajas: list = field(default_factory=list)  # recuadros a pixelar, ya con margen
    liberados: set = field(default_factory=set)  # tracks que se muestran nítidos
    censuradas: int = 0  # personas visibles en este cuadro que salen pixeladas
    liberadas: int = 0


class Censor:
    def __init__(self, margen: float = MARGEN, retencion_s: float = RETENCION_S, vigencia_qr_s: float = VIGENCIA_QR_S):
        self.margen = margen
        self.retencion_s = retencion_s
        self.vigencia_qr_s = vigencia_qr_s
        self._ultimas: dict = {}  # clave -> (caja, t): personas censuradas vistas hace poco

    def liberado(self, track, trabajador_por_track, qr_visto, vigentes, t) -> bool:
        if track is None or track not in trabajador_por_track:
            return False
        if f"TRAB:{trabajador_por_track[track]}" not in vigentes:
            return False
        return t - qr_visto.get(track, float("-inf")) <= self.vigencia_qr_s

    def decidir(self, detecciones, trabajador_por_track, qr_visto, vigentes, t) -> Decision:
        d = Decision()
        presentes = set()
        for i, p in enumerate(x for x in detecciones if x.clase == "person"):
            if self.liberado(p.track, trabajador_por_track, qr_visto, vigentes, t):
                d.liberados.add(p.track)
                d.liberadas += 1
                self._ultimas.pop(p.track, None)
                continue
            d.censuradas += 1
            d.cajas.append(con_margen(p.caja, self.margen))
            # Las personas sin track también se retienen 1 s, con una clave propia de este cuadro.
            clave = p.track if p.track is not None else ("sin_track", t, i)
            self._ultimas[clave] = (p.caja, t)
            presentes.add(clave)

        for clave, (caja, visto) in list(self._ultimas.items()):
            if clave in presentes:
                continue
            if t - visto > self.retencion_s or clave in d.liberados:
                del self._ultimas[clave]
            else:
                d.cajas.append(con_margen(caja, self.margen))
        return d


def pixelar(cuadro, cajas, bloques: int = BLOQUES) -> None:
    """Pixela en el mismo arreglo: después de esto el cuadro original ya no existe."""
    alto, ancho = cuadro.shape[:2]
    for caja in cajas:
        x1, y1, x2, y2 = (int(round(v)) for v in caja)
        x1, y1, x2, y2 = max(0, x1), max(0, y1), min(ancho, x2), min(alto, y2)
        w, h = x2 - x1, y2 - y1
        if w <= 0 or h <= 0:
            continue
        lado = max(1, max(w, h) // bloques)
        roi = cuadro[y1:y2, x1:x2]
        chico = cv2.resize(roi, (max(1, w // lado), max(1, h // lado)), interpolation=cv2.INTER_AREA)
        roi[:] = cv2.resize(chico, (w, h), interpolation=cv2.INTER_NEAREST)
