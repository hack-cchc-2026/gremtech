"""Lectura de códigos QR: pyzbar y, de respaldo, cv2.QRCodeDetector."""

from __future__ import annotations

import re
from dataclasses import dataclass

try:
    import cv2
except ImportError:  # permite usar clasificar() y LecturaQR sin opencv instalado
    cv2 = None

try:
    from pyzbar import pyzbar
    from pyzbar.pyzbar import ZBarSymbol
except Exception:  # falta la DLL de zbar u otro problema de carga
    pyzbar = None

ZONA = re.compile(r"^ZONA:(Z-[A-Z0-9]+)$")
TRAB = re.compile(r"^TRAB:(W-\d{3,})$")
PELIGRO = re.compile(r"^(?:PELIGRO:[A-Z_]+|MAQ:[A-Z_]+)$")


@dataclass
class LecturaQR:
    texto: str
    caja: tuple[float, float, float, float]  # x1, y1, x2, y2

    @property
    def centro(self) -> tuple[float, float]:
        x1, y1, x2, y2 = self.caja
        return (x1 + x2) / 2, (y1 + y2) / 2


def clasificar(texto: str) -> tuple[str, str] | None:
    """Devuelve (tipo, valor): ("zona", "Z-B"), ("trab", "W-001") o ("peligro", "PELIGRO:CARGA")."""
    texto = texto.strip().upper()
    if m := ZONA.match(texto):
        return "zona", m.group(1)
    if m := TRAB.match(texto):
        return "trab", m.group(1)
    if PELIGRO.match(texto):
        return "peligro", texto
    return None


OPENCV_CADA = 3


class LectorQR:
    def __init__(self):
        if cv2 is None:
            raise ModuleNotFoundError("No module named 'cv2'")
        self._cv = cv2.QRCodeDetector()
        self._cuadro = 0

    def leer(self, cuadro) -> list[LecturaQR]:
        gris = cv2.cvtColor(cuadro, cv2.COLOR_BGR2GRAY)
        self._cuadro += 1
        lecturas = self._pyzbar(gris) if pyzbar else []
        # OpenCV es el respaldo de pyzbar y cuesta lo mismo: con pyzbar instalado se prueba
        # uno de cada OPENCV_CADA cuadros, para no duplicar el tiempo cuando no hay QR a la vista.
        if lecturas or (pyzbar and self._cuadro % OPENCV_CADA):
            return lecturas
        return self._opencv(gris)

    @staticmethod
    def _pyzbar(gris) -> list[LecturaQR]:
        salida = []
        for s in pyzbar.decode(gris, symbols=[ZBarSymbol.QRCODE]):
            texto = s.data.decode("utf-8", errors="ignore")
            r = s.rect
            salida.append(LecturaQR(texto, (r.left, r.top, r.left + r.width, r.top + r.height)))
        return salida

    def _opencv(self, gris) -> list[LecturaQR]:
        try:
            ok, textos, puntos, _ = self._cv.detectAndDecodeMulti(gris)
        except cv2.error:
            return []
        if not ok or puntos is None:
            return []
        salida = []
        for texto, p in zip(textos, puntos):
            if texto:
                xs, ys = p[:, 0], p[:, 1]
                salida.append(LecturaQR(texto, (float(xs.min()), float(ys.min()), float(xs.max()), float(ys.max()))))
        return salida
