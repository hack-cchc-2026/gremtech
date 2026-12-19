"""Video falso para desarrollar la pantalla «En vivo» sin modelos ni cámara. Solo librería estándar.

    python vision/video_falso.py                 # http://127.0.0.1:8081/video  (página de prueba en /)
    python vision/video_falso.py --puerto 8090

Sirve los JPEG sintéticos de docs/ejemplos/video_falso/ (los genera docs/generar_video_falso.py) a
10 fps con el mismo servidor de video.py: mismo multipart, mismos encabezados (X-Ts incluido), solo
en 127.0.0.1, solo a un Host local y máximo 3 clientes. Cada cuadro trae en grande su décima de
segundo y se entrega el de la décima actual, así se ve que el video avanza.
"""

from __future__ import annotations

import argparse
import sys
import threading
import time
from pathlib import Path

import evento
import video

CARPETA = Path(__file__).resolve().parents[1] / "docs" / "ejemplos" / "video_falso"
FPS = 10


def cargar_cuadros(carpeta: Path = CARPETA) -> list[bytes]:
    """Los cuadro_*.jpg de la carpeta, en orden. Error claro si faltan o no son JPEG."""
    rutas = sorted(Path(carpeta).glob("cuadro_*.jpg"), key=lambda r: int(r.stem.split("_")[1]))
    if not rutas:
        raise FileNotFoundError(f"no hay cuadro_*.jpg en {carpeta}; genéralos con python docs/generar_video_falso.py")
    cuadros = []
    for ruta in rutas:
        datos = ruta.read_bytes()
        if not (datos.startswith(b"\xff\xd8") and datos.endswith(b"\xff\xd9")):
            raise ValueError(f"{ruta} no es un JPEG completo")
        cuadros.append(datos)
    return cuadros


def indice(t: float, n: int, fps: float = FPS) -> int:
    """Cuadro de la décima actual: cuadro_3.jpg sale entre x,3 y x,4 s del reloj."""
    return int(t * fps) % n


class VideoFalso:
    def __init__(self, puerto: int = video.PUERTO, carpeta: Path = CARPETA, fps: float = FPS):
        self.cuadros = cargar_cuadros(carpeta)
        self.fps = fps
        self.servidor = video.ServidorVideo(puerto)
        self._parar = threading.Event()
        self._hilo: threading.Thread | None = None

    @property
    def url(self) -> str:
        return self.servidor.url

    def iniciar(self) -> "VideoFalso":
        self.servidor.iniciar()
        self._hilo = threading.Thread(target=self._emitir, name="video-falso", daemon=True)
        self._hilo.start()
        return self

    def _emitir(self) -> None:
        intervalo = 1.0 / self.fps
        proximo = time.monotonic()
        while not self._parar.is_set():
            jpeg = self.cuadros[indice(time.time(), len(self.cuadros), self.fps)]
            self.servidor.transmision.publicar_jpeg(jpeg, evento.marca_tiempo())  # sin clientes no hace nada
            proximo += intervalo
            espera = proximo - time.monotonic()
            if espera < 0:  # se atrasó (p. ej. el PC se durmió): no intenta ponerse al día
                proximo, espera = time.monotonic(), 0.0
            self._parar.wait(espera)

    def detener(self) -> None:
        self._parar.set()
        if self._hilo:
            self._hilo.join(timeout=2)
        self.servidor.detener()


def main(argv=None) -> int:
    p = argparse.ArgumentParser(description="Video MJPEG falso (sintético) para la pantalla En vivo")
    p.add_argument("--puerto", type=int, default=video.PUERTO)
    args = p.parse_args(argv)
    try:
        falso = VideoFalso(args.puerto).iniciar()
    except OSError as e:
        print(f"[video_falso] no pude abrir 127.0.0.1:{args.puerto} ({e}); usa otro --puerto", file=sys.stderr)
        return 1
    print(f"[video_falso] {len(falso.cuadros)} cuadros sintéticos a {FPS} fps en {falso.url} "
          f"(página de prueba en http://127.0.0.1:{falso.servidor.puerto}/). Ctrl+C para salir.",
          file=sys.stderr, flush=True)
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        pass
    finally:
        falso.detener()
    return 0


if __name__ == "__main__":
    sys.exit(main())
