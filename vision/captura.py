"""Captura de cuadros desde una webcam o un archivo de video."""

from __future__ import annotations

import sys
import threading
import time

import cv2

ANCHO, ALTO, FPS = 1280, 720, 30


def es_webcam(fuente: str) -> bool:
    return str(fuente).isdigit()


class Captura:
    """Entrega cuadros BGR con `leer()`.

    Webcam: un hilo lee sin parar y `leer()` devuelve siempre el cuadro más
    reciente, para no acumular retraso cuando la detección va más lenta que
    la cámara. Video: se leen todos los cuadros en orden.
    """

    def __init__(self, fuente: str):
        self.tipo = "webcam" if es_webcam(fuente) else "video"
        if self.tipo == "webcam":
            api = cv2.CAP_DSHOW if sys.platform == "win32" else cv2.CAP_ANY
            self.cap = cv2.VideoCapture(int(fuente), api)
            # MJPG primero: con DirectShow muchas webcams USB solo dan 720p a 30 fps en MJPG.
            self.cap.set(cv2.CAP_PROP_FOURCC, cv2.VideoWriter_fourcc(*"MJPG"))
            self.cap.set(cv2.CAP_PROP_FRAME_WIDTH, ANCHO)
            self.cap.set(cv2.CAP_PROP_FRAME_HEIGHT, ALTO)
            self.cap.set(cv2.CAP_PROP_FPS, FPS)
        else:
            self.cap = cv2.VideoCapture(str(fuente))
        if not self.cap.isOpened():
            raise RuntimeError(f"No se pudo abrir la fuente {fuente!r}")

        self.ancho = int(self.cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        self.alto = int(self.cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        self.fps_fuente = self.cap.get(cv2.CAP_PROP_FPS)

        self._cuadro = None
        self._lock = threading.Lock()
        self._nuevo = threading.Event()
        self._activo = True
        self._hilo = None
        if self.tipo == "webcam":
            self._hilo = threading.Thread(target=self._leer_continuo, daemon=True)
            self._hilo.start()

    def _leer_continuo(self) -> None:
        while self._activo:
            ok, cuadro = self.cap.read()
            if not ok:
                time.sleep(0.01)
                continue
            with self._lock:
                self._cuadro = cuadro
            self._nuevo.set()

    def leer(self):
        """Devuelve el siguiente cuadro, o None si la fuente terminó."""
        if self.tipo == "video":
            ok, cuadro = self.cap.read()
            return cuadro if ok else None
        fin = time.monotonic() + 5
        while True:
            # Se entrega y se suelta: la captura no se queda con una copia sin censurar.
            with self._lock:
                cuadro, self._cuadro = self._cuadro, None
            if cuadro is not None:
                return cuadro
            restante = fin - time.monotonic()
            if restante <= 0 or not self._nuevo.wait(restante):
                return None
            self._nuevo.clear()

    def cerrar(self) -> None:
        self._activo = False
        if self._hilo:
            self._hilo.join(timeout=1)
        self.cap.release()
