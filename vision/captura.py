"""Captura de cuadros desde una webcam o un archivo de video."""

from __future__ import annotations

import sys
import threading
import time

import cv2

ANCHO, ALTO, FPS = 1440, 1080, 30
# Lo que se procesa: más ancho que esto se reduce (detección, QR y censura cuestan por píxel).
ANCHO_MAX = 1280


def parsear_resolucion(texto: str) -> tuple[int, int]:
    ancho, _, alto = texto.lower().partition("x")
    if not (ancho.isdigit() and alto.isdigit()):
        raise ValueError(f"Resolución inválida {texto!r}: use ANCHOxALTO, por ejemplo 1920x1080")
    return int(ancho), int(alto)


def es_webcam(fuente: str) -> bool:
    return str(fuente).isdigit()


def es_url(fuente: str) -> bool:
    """Cámara por red, p. ej. un celular en altura con una app de cámara IP (http://... o rtsp://...)."""
    return str(fuente).lower().startswith(("http://", "https://", "rtsp://", "rtsps://"))


class Captura:
    """Entrega cuadros BGR con `leer()`.

    Webcam: un hilo lee sin parar y `leer()` devuelve siempre el cuadro más
    reciente, para no acumular retraso cuando la detección va más lenta que
    la cámara. Video: se leen todos los cuadros en orden; con `tiempo_real` se saltan los cuadros
    atrasados (y se espera si la detección va más rápido), para que un video de obra se vea a su
    velocidad y no en cámara lenta; con `repetir` vuelve al inicio al terminar (demo en bucle).
    """

    def __init__(self, fuente: str, resolucion: tuple[int, int] = (ANCHO, ALTO), ancho_max: int = ANCHO_MAX,
                 repetir: bool = False, tiempo_real: bool = False, reloj=time.monotonic):
        # Una URL es en vivo como la webcam: se entrega siempre el cuadro más reciente.
        self.tipo = "webcam" if es_webcam(fuente) or es_url(fuente) else "video"
        if es_url(fuente):
            self.cap = cv2.VideoCapture(str(fuente))
        elif self.tipo == "webcam":
            api = cv2.CAP_DSHOW if sys.platform == "win32" else cv2.CAP_ANY
            self.cap = cv2.VideoCapture(int(fuente), api)
            # MJPG primero: con DirectShow muchas webcams USB solo dan 720p a 30 fps en MJPG.
            # Se pide 4:3 (1440x1080) y se reduce a ANCHO_MAX. En la webcam 2K probada los modos 16:9 son
            # un recorte del sensor: 1440x1080 ve ~37 % más ancho que 1080p y más alto, a 26 fps.
            # Una webcam sin ese modo entrega el más cercano que tenga.
            self.cap.set(cv2.CAP_PROP_FOURCC, cv2.VideoWriter_fourcc(*"MJPG"))
            self.cap.set(cv2.CAP_PROP_FRAME_WIDTH, resolucion[0])
            self.cap.set(cv2.CAP_PROP_FRAME_HEIGHT, resolucion[1])
            self.cap.set(cv2.CAP_PROP_FPS, FPS)
        else:
            self.cap = cv2.VideoCapture(str(fuente))
        if not self.cap.isOpened():
            raise RuntimeError(f"No se pudo abrir la fuente {fuente!r}")

        self.ancho_camara = int(self.cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        self.alto_camara = int(self.cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        self.fps_fuente = self.cap.get(cv2.CAP_PROP_FPS)
        self._escala = min(1.0, ancho_max / self.ancho_camara) if self.ancho_camara else 1.0
        self.ancho = round(self.ancho_camara * self._escala)
        self.alto = round(self.alto_camara * self._escala)

        self._repetir = repetir
        self._tiempo_real = tiempo_real and self.fps_fuente > 0
        self._reloj = reloj
        self._inicio = None  # reloj del cuadro 0 de la vuelta actual
        self._pos = 0  # siguiente cuadro que entrega cap.read()
        self.vueltas = 0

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
            cuadro = self._reducir(cuadro)
            with self._lock:
                self._cuadro = cuadro
            self._nuevo.set()

    def leer(self):
        """Devuelve el siguiente cuadro, o None si la fuente terminó."""
        if self.tipo == "video":
            cuadro = self._leer_video()
            if cuadro is None and self._repetir and self._volver_al_inicio():
                cuadro = self._leer_video()
            return self._reducir(cuadro) if cuadro is not None else None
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

    def _leer_video(self):
        if self._tiempo_real:
            ahora = self._reloj()
            if self._inicio is None:
                self._inicio = ahora
            objetivo = int((ahora - self._inicio) * self.fps_fuente)
            # Atrasados: se descartan sin decodificar (grab) para alcanzar el reloj.
            while self._pos < objetivo:
                if not self.cap.grab():
                    return None
                self._pos += 1
            # Adelantados: se espera a que toque el cuadro.
            espera = self._inicio + self._pos / self.fps_fuente - ahora
            if espera > 0:
                time.sleep(min(espera, 1.0))
        ok, cuadro = self.cap.read()
        if not ok:
            return None
        self._pos += 1
        return cuadro

    def _volver_al_inicio(self) -> bool:
        if not self.cap.set(cv2.CAP_PROP_POS_FRAMES, 0):
            return False
        self._pos = 0
        self._inicio = None
        self.vueltas += 1
        return True

    def _reducir(self, cuadro):
        if self._escala >= 1.0:
            return cuadro
        return cv2.resize(cuadro, (self.ancho, self.alto), interpolation=cv2.INTER_AREA)

    def cerrar(self) -> None:
        self._activo = False
        if self._hilo:
            self._hilo.join(timeout=1)
        self.cap.release()
