"""Video censurado hacia el backend publicado: POST {BACKEND_URL}/api/video/{camara}/cuadro.

Con `--video-remoto casco|altura` la visión sube cada cuadro **ya censurado** una sola vez y el
backend lo reparte a todos los que abren la web (cualquier teléfono con el link y la clave). El
video sin censura nunca sale del equipo. Se usa la misma `Transmision` que el servidor local: el
mismo fallo cerrado (si la censura falla, `suspender` y no sale nada) y el mismo tope de fps.

Solo se manda el último cuadro: si la red se atrasa, los cuadros viejos se saltan.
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
FPS_REMOTO = 8
ANCHO_MAX = 960  # ancho del cuadro que viaja: alcanza para el teléfono y cuida la subida
CALIDAD_REMOTO = 70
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
    """POST con una sesión persistente: por internet, abrir HTTPS por cuadro baja a menos de 1 fps."""
    import requests

    sesion = requests.Session()
    return lambda url, jpeg, cabeceras: sesion.post(url, data=jpeg, headers=cabeceras, timeout=TIMEOUT_S).status_code


class EnvioVideo:
    """Misma cara que `video.ServidorVideo` para main.py: quiere_cuadro, publicar, suspender, detener."""

    def __init__(self, camara: str, backend_url: str | None = None, post=None,
                 fps_max: float = FPS_REMOTO, calidad: int = CALIDAD_REMOTO, ancho_max: int = ANCHO_MAX,
                 log=None):
        if camara not in CAMARAS:
            raise ValueError(f"cámara {camara!r}: usa casco o altura")
        self.camara = camara
        self.url = (backend_url or BACKEND_URL).rstrip("/") + f"/api/video/{camara}/cuadro"
        self.ancho_max = ancho_max
        # Un solo "cliente": el hilo que sube al backend.
        self.transmision = video.Transmision(fps_max=fps_max, max_clientes=1, calidad=calidad)
        self._post = post or _post_con_sesion()
        self._log = log or (lambda texto: print(f"[vision] {texto}", file=sys.stderr, flush=True))
        self._hilo = None
        self.enviados = 0
        self.fallidos = 0
        self._ultimo_aviso = float("-inf")
        self._visto = self.transmision.entrar()

    def iniciar(self) -> "EnvioVideo":
        self._hilo = threading.Thread(target=self._enviar, name="video-remoto", daemon=True)
        self._hilo.start()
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
        if self._hilo:
            self._hilo.join(timeout=TIMEOUT_S + 1)

    # --- hilo de envío ---

    def _avisar(self, texto: str) -> None:
        ahora = time.monotonic()
        if ahora - self._ultimo_aviso >= AVISO_S:
            self._ultimo_aviso = ahora
            self._log(f"video remoto: {texto}")

    def _enviar(self) -> None:
        visto = self._visto or 0
        while not self.transmision.cerrada:
            listo = self.transmision.esperar(visto)
            if listo is None:
                continue
            visto, jpeg, ts = listo
            cabeceras = empresa.cabeceras({"Content-Type": "image/jpeg", "X-Ts": ts})
            try:
                codigo = self._post(self.url, jpeg, cabeceras)
            except Exception as e:  # noqa: BLE001 - sin red se sigue con el cuadro siguiente
                self.fallidos += 1
                self._avisar(f"no se pudo enviar ({type(e).__name__}); sigo intentando")
                continue
            if codigo in (200, 201, 204):
                self.enviados += 1
            else:
                self.fallidos += 1
                motivo = " (¿falta GREMTECH_CLAVE_ACCESO?)" if codigo == 401 else ""
                self._avisar(f"el backend respondió {codigo}{motivo}")
