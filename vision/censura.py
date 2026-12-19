"""Censura: toda persona se pixela salvo la que tiene un TRAB:W-xxx con consentimiento vigente.

Reglas contra fugas:
- Una persona sin número de seguimiento se pixela siempre.
- Si una persona censurada deja de detectarse, su último recuadro se sigue pixelando 1 s.
- Una persona liberada vuelve a censurarse si pasan más de 3 s sin volver a leer su QR.
- Si el consentimiento se revoca, se censura en cuanto la consulta trae la lista nueva.

Modo silueta: a cada persona censurada se le asigna la máscara de segmentación con mayor
IoU con su recuadro (mínimo 0,3); se dilata y se pixela solo dentro de ella. Falla cerrado:
sin máscara que calce, sin segmentación (`mascaras=None`) o en un recuadro retenido, se
pixela el recuadro completo con margen.
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field

import cv2
import numpy as np

MARGEN = float(os.environ.get("VISION_CENSURA_MARGEN") or 0.15)
RETENCION_S = 1.0
VIGENCIA_QR_S = 3.0
BLOQUES = 12  # cuadros del pixelado a lo largo del lado mayor del recuadro
IOU_MASCARA = 0.3
DILATACION = 0.04  # kernel de dilatación: 4 % de la altura del recuadro
DILATACION_MIN_PX = 7


def con_margen(caja, margen: float):
    x1, y1, x2, y2 = caja
    mx, my = (x2 - x1) * margen, (y2 - y1) * margen
    return x1 - mx, y1 - my, x2 + mx, y2 + my


@dataclass
class Decision:
    cajas: list = field(default_factory=list)  # recuadros a pixelar, ya con margen
    siluetas: list = field(default_factory=list)  # (Mascara, caja de la persona) a pixelar por dentro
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

    def decidir(self, detecciones, trabajador_por_track, qr_visto, vigentes, t, mascaras=None, contar_huerfanas: bool = True) -> Decision:
        """`mascaras`: lista de `segmentacion.Mascara`, o None para censurar por recuadro.

        `contar_huerfanas=False` cuando las máscaras son de un cuadro anterior: las huérfanas
        se pixelan igual (por si había alguien ahí), pero no se suman a `censuradas`.
        """
        d = Decision()
        presentes = set()
        personas = [x for x in detecciones if x.clase == "person"]
        mascara_de = asignar_mascaras(personas, mascaras) if mascaras is not None else {}
        for i, p in enumerate(personas):
            if self.liberado(p.track, trabajador_por_track, qr_visto, vigentes, t):
                d.liberados.add(p.track)
                d.liberadas += 1
                self._ultimas.pop(p.track, None)
                continue
            d.censuradas += 1
            if i in mascara_de:
                d.siluetas.append((mascara_de[i], p.caja))
            else:
                d.cajas.append(con_margen(p.caja, self.margen))
            # Las personas sin track también se retienen 1 s, con una clave propia de este cuadro.
            clave = p.track if p.track is not None else ("sin_track", t, i)
            self._ultimas[clave] = (p.caja, t)
            presentes.add(clave)

        # Máscara sin persona (ni censurada ni liberada): la ve el segmentador pero no YOLO-World.
        usadas = {id(m) for m in mascara_de.values()}
        for m in mascaras or []:
            if id(m) not in usadas:
                h, w = m.recorte.shape
                d.siluetas.append((m, (m.x, m.y, m.x + w, m.y + h)))
                if contar_huerfanas:
                    d.censuradas += 1

        for clave, (caja, visto) in list(self._ultimas.items()):
            if clave in presentes:
                continue
            if t - visto > self.retencion_s or clave in d.liberados:
                del self._ultimas[clave]
            else:
                d.cajas.append(con_margen(caja, self.margen))
        return d


def asignar_mascaras(personas, mascaras, minimo: float = IOU_MASCARA) -> dict:
    """Índice de persona -> máscara, uno a uno y por mayor IoU.

    Entran todas las personas, también las liberadas, para que la máscara de una
    persona liberada no termine asignada a una censurada vecina.
    """
    pares = sorted(
        ((m.iou(p.caja), i, j) for i, p in enumerate(personas) for j, m in enumerate(mascaras)),
        key=lambda x: x[0],
        reverse=True,
    )
    asignadas, usadas = {}, set()
    for valor, i, j in pares:
        if valor < minimo:
            break
        if i in asignadas or j in usadas:
            continue
        asignadas[i] = mascaras[j]
        usadas.add(j)
    return asignadas


def aplicar(cuadro, decision: Decision) -> None:
    """Pixela siluetas y recuadros en el mismo arreglo."""
    for mascara, caja in decision.siluetas:
        pixelar_silueta(cuadro, mascara, caja)
    pixelar(cuadro, decision.cajas)


def _lado_bloque(caja, bloques: int) -> int:
    return max(1, int(max(caja[2] - caja[0], caja[3] - caja[1])) // bloques)


def _pixelado(roi, lado: int):
    h, w = roi.shape[:2]
    chico = cv2.resize(roi, (max(1, w // lado), max(1, h // lado)), interpolation=cv2.INTER_AREA)
    return cv2.resize(chico, (w, h), interpolation=cv2.INTER_NEAREST)


def kernel_dilatacion(caja) -> int:
    return max(DILATACION_MIN_PX, int(round(DILATACION * (caja[3] - caja[1]))))


def dilatar(m, k: int):
    """Dilata la máscara (uint8 0/1) con una elipse de lado `k`.

    Con `k` grande (persona cerca de la cámara) la dilatación exacta tarda decenas de ms; se hace
    sobre una grilla de celdas de `s` px (máximo por celda) con un radio en celdas que suma 2 de
    margen. Así nunca cubre menos que la dilatación exacta, solo algo más: sigue fallando cerrado.
    """
    s = k // 8
    if s < 2:
        return cv2.dilate(m, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k, k)))
    h, w = m.shape
    alto, ancho = -(-h // s) * s, -(-w // s) * s
    p = np.zeros((alto, ancho), np.uint8)
    p[:h, :w] = m
    chica = p.reshape(alto // s, s, ancho // s, s).max(axis=(1, 3))
    lado = 2 * int(np.ceil(k / 2 / s + 2)) + 1
    chica = cv2.dilate(chica, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (lado, lado)))
    return cv2.resize(chica, (ancho, alto), interpolation=cv2.INTER_NEAREST)[:h, :w]


def pixelar_silueta(cuadro, mascara, caja, bloques: int = BLOQUES) -> None:
    """Pixela solo dentro de la máscara dilatada; el fondo queda intacto."""
    alto, ancho = cuadro.shape[:2]
    k = kernel_dilatacion(caja)
    mh, mw = mascara.recorte.shape
    x0, y0 = max(0, mascara.x - k), max(0, mascara.y - k)
    x1, y1 = min(ancho, mascara.x + mw + k), min(alto, mascara.y + mh + k)
    if x1 <= x0 or y1 <= y0:
        return
    m = np.zeros((y1 - y0, x1 - x0), np.uint8)
    ox, oy = mascara.x - x0, mascara.y - y0
    m[oy : oy + mh, ox : ox + mw] = mascara.recorte[: y1 - y0 - oy, : x1 - x0 - ox]
    m = dilatar(m, k).astype(bool)
    roi = cuadro[y0:y1, x0:x1]
    np.copyto(roi, _pixelado(roi, _lado_bloque(caja, bloques)), where=m[:, :, None])


def pixelar(cuadro, cajas, bloques: int = BLOQUES) -> None:
    """Pixela en el mismo arreglo: después de esto el cuadro original ya no existe."""
    alto, ancho = cuadro.shape[:2]
    for caja in cajas:
        x1, y1, x2, y2 = (int(round(v)) for v in caja)
        x1, y1, x2, y2 = max(0, x1), max(0, y1), min(ancho, x2), min(alto, y2)
        w, h = x2 - x1, y2 - y1
        if w <= 0 or h <= 0:
            continue
        roi = cuadro[y1:y2, x1:x2]
        roi[:] = _pixelado(roi, max(1, max(w, h) // bloques))
