"""Video censurado hacia el backend publicado: POST {BACKEND_URL}/api/video/{camara}/cuadro.

Con `--video-remoto casco|altura` la visión sube cada cuadro **ya censurado** una sola vez y el
backend lo reparte a todos los que abren la web (cualquier teléfono con el link y la clave). El
video sin censura nunca sale del equipo. Se usa la misma `Transmision` que el servidor local: el
mismo fallo cerrado (si la censura falla, `suspender` y no sale nada) y el mismo tope de fps.

Solo se manda el último cuadro: si la red se atrasa, los cuadros viejos se saltan.

Por internet cada POST tarda lo que tarda la ida y vuelta (unos 200 ms a Railway), así que con un solo
hilo el video no pasa de ~4 fps aunque el cuadro pese poco. Por eso hay varios hilos de envío
(`HILOS`), cada uno con su conexión: se reparten los cuadros en orden y el video llega a `FPS_REMOTO`.
"""

from __future__ import annotations

import os
import sys
import threading
import time

import empresa
import video

BACKEND_URL = os.environ.get("BACKEND_URL", "http://localhost:8080")
CAMARAS = ("casco", "altura")
FPS_REMOTO = 10
HILOS = 3  # POST en paralelo: la velocidad ya no depende de la ida y vuelta de un solo envío
ANCHO_MAX = 960  # ancho del cuadro que viaja: alcanza para el teléfono y cuida la subida
CALIDAD_REMOTO = 62  # un poco menos de peso por cuadro: con más fps la subida del equipo no se llena
TIMEOUT_S = 4.0
AVISO_S = 10.0


def reducir(cuadro, ancho_max: int = ANCHO_MAX):
    """Copia más chica si el cuadro pasa de `ancho_max` (mantiene la proporción)."""
    alto, ancho = cuadro.shape[:2]
    if ancho <= ancho_max:
        return cuadro
    import cv2

    nuevo_alto = max(1, round(alto * ancho_max / ancho))
    return cv2.resize(cuadro, (ancho_max, nuevo_alto), interpolation=cv2.INTER_AREA)


def _post_con_sesion():
    """POST con una sesión persistente por hilo: por internet, abrir HTTPS por cuadro baja a menos de 1 fps."""
    import requests

    local = threading.local()

    def post(url, jpeg, cabeceras):
        if not hasattr(local, "sesion"):  # `requests.Session` no es para compartir entre hilos
            local.sesion = requests.Session()
        return local.sesion.post(url, data=jpeg, headers=cabeceras, timeout=TIMEOUT_S).status_code

    return post


class EnvioVideo:
    """Misma cara que `video.ServidorVideo` para main.py: quiere_cuadro, publicar, suspender, detener."""

    def __init__(self, camara: str, backend_url: str | None = None, post=None,
                 fps_max: float = FPS_REMOTO, calidad: int = CALIDAD_REMOTO, ancho_max: int = ANCHO_MAX,
                 log=None, hilos: int = HILOS):
        if camara not in CAMARAS:
            raise ValueError(f"cámara {camara!r}: usa casco o altura")
        self.camara = camara
        self.url = (backend_url or BACKEND_URL).rstrip("/") + f"/api/video/{camara}/cuadro"
        self.ancho_max = ancho_max
        # Un solo "cliente": el hilo que sube al backend.
        self.transmision = video.Transmision(fps_max=fps_max, max_clientes=1, calidad=calidad)
        self._post = post or _post_con_sesion()
        self._log = log or (lambda texto: print(f"[vision] {texto}", file=sys.stderr, flush=True))
        self._hilos = []
        self._n_hilos = max(1, hilos)
        self._turno = threading.Lock()  # un hilo a la vez toma el siguiente cuadro; luego envía en paralelo
        self._contar = threading.Lock()
        self.enviados = 0
        self.fallidos = 0
        self._ultimo_aviso = float("-inf")
        self._visto = self.transmision.entrar() or 0

    def iniciar(self) -> "EnvioVideo":
        for n in range(self._n_hilos):
            hilo = threading.Thread(target=self._enviar, name=f"video-remoto-{n}", daemon=True)
            hilo.start()
            self._hilos.append(hilo)
        return self

    # --- lado de la visión (igual que ServidorVideo) ---

    def quiere_cuadro(self) -> bool:
        return self.transmision.quiere_cuadro()

    def publicar(self, cuadro, ts: str) -> bool:
        return self.transmision.publicar(reducir(cuadro, self.ancho_max), ts)

    def suspender(self, motivo: str | None = None) -> None:
        self.transmision.suspender(motivo)

    def detener(self) -> None:
        self.transmision.cerrar()
        for hilo in self._hilos:
            hilo.join(timeout=TIMEOUT_S + 1)

    # --- hilo de envío ---

    def _avisar(self, texto: str) -> None:
        ahora = time.monotonic()
        if ahora - self._ultimo_aviso >= AVISO_S:
            self._ultimo_aviso = ahora
            self._log(f"video remoto: {texto}")

    def _siguiente(self):
        """El cuadro que sigue al último repartido, o None si no llegó ninguno a tiempo."""
        with self._turno:
            listo = self.transmision.esperar(self._visto)
            if listo is not None:
                self._visto = listo[0]
            return listo

    def _enviar(self) -> None:
        while not self.transmision.cerrada:
            listo = self._siguiente()
            if listo is None:
                continue
            _, jpeg, ts = listo
            cabeceras = empresa.cabeceras({"Content-Type": "image/jpeg", "X-Ts": ts})
            try:
                codigo = self._post(self.url, jpeg, cabeceras)
            except Exception as e:  # noqa: BLE001 - sin red se sigue con el cuadro siguiente
                with self._contar:
                    self.fallidos += 1
                self._avisar(f"no se pudo enviar ({type(e).__name__}); sigo intentando")
                continue
            if codigo in (200, 201, 204):
                with self._contar:
                    self.enviados += 1
            else:
                with self._contar:
                    self.fallidos += 1
                motivo = " (¿falta GREMTECH_CLAVE_ACCESO?)" if codigo == 401 else ""
                self._avisar(f"el backend respondió {codigo}{motivo}")
