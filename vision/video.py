"""Video censurado en MJPEG para la pantalla «En vivo» de la app (web/src/CensoredCamera.jsx).

Solo con `--video-puerto` (apagado por defecto). Escucha únicamente en 127.0.0.1, porque el
proxy de Vite (GREMTECH_CENSORED_STREAM_URL) solo acepta una fuente de loopback:

    GET /video  multipart/x-mixed-replace; un JPEG (calidad 75) por parte, con X-Ts
    GET /       página mínima con <img src="/video"> para probar

Lo que entra a `publicar` es una copia del cuadro ya censurado y sin etiquetas (main.py la saca
antes de dibujar). Si el proceso de un cuadro falla, main llama a `suspender`: no sale nada más,
ni siquiera un cuadro que se estaba codificando, hasta el próximo cuadro bueno.

El bucle de visión solo deja la copia y sigue: un hilo codifica el JPEG y cada cliente tiene el
suyo. Un cliente lento se salta cuadros (siempre recibe el último) y nunca frena la visión.

OpenCV solo se importa al codificar: video_falso.py usa este mismo servidor con JPEG ya hechos
(`publicar_jpeg`) y corre solo con la librería estándar.
"""

from __future__ import annotations

import re
import select
import socket
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOST = "127.0.0.1"  # fijo: nunca se escucha en otra interfaz
PUERTO = 8081
FPS_MAX = 15
MAX_CLIENTES = 3
CALIDAD_JPEG = 75
LIMITE = "gremtechcuadro"  # separador entre partes del multipart
ESPERA_S = 1.0  # cada cuánto un cliente sin cuadros nuevos revisa si se desconectó
TIMEOUT_ESCRITURA_S = 10.0  # un cliente que no lee en este tiempo se corta
# Contra DNS rebinding: solo se responde a un Host local (el proxy de Vite manda 127.0.0.1:PUERTO).
HOST_LOCAL = re.compile(r"^(localhost|127\.0\.0\.1|\[::1\])(:\d+)?$", re.I)

PAGINA = """<!doctype html>
<html lang="es">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Gremtech · video censurado</title>
<body style="margin:0;background:#111;color:#ddd;font:14px system-ui,sans-serif">
<p style="margin:8px 12px">Video censurado (prueba local). Si no hay cuadros, la censura está detenida o no hay cámara.</p>
<img src="/video" alt="Video censurado de la cámara" style="display:block;max-width:100%;height:auto">
</body>
</html>
"""


def codificar(cuadro, calidad: int = CALIDAD_JPEG) -> bytes:
    import cv2  # aquí y no arriba: video_falso.py no lo necesita

    ok, buf = cv2.imencode(".jpg", cuadro, [cv2.IMWRITE_JPEG_QUALITY, calidad])
    if not ok:
        raise RuntimeError("no se pudo codificar el cuadro en JPEG")
    return buf.tobytes()


def parte(jpeg: bytes, ts: str) -> bytes:
    cabecera = (f"--{LIMITE}\r\nContent-Type: image/jpeg\r\nContent-Length: {len(jpeg)}\r\n"
                f"X-Ts: {ts}\r\n\r\n").encode("ascii")
    return cabecera + jpeg + b"\r\n"


class Transmision:
    """Último cuadro censurado, en JPEG, para los clientes. Seguro entre hilos."""

    def __init__(self, fps_max: float = FPS_MAX, max_clientes: int = MAX_CLIENTES, calidad: int = CALIDAD_JPEG,
                 espera_s: float = ESPERA_S, reloj=time.perf_counter):
        self.intervalo = 1.0 / fps_max
        self.max_clientes = max_clientes
        self.calidad = calidad
        self.espera_s = espera_s
        self._reloj = reloj
        self._cond = threading.Condition()
        self._pendiente = None  # (cuadro, ts, generación) que espera al codificador
        self._listo = None  # (número, jpeg, ts) del último cuadro codificado
        self._numero = 0
        self._generacion = 0  # sube con cada falla: lo que se estaba codificando ya no sale
        self._proximo = float("-inf")  # desde cuándo se acepta otro cuadro (máximo fps_max)
        self.clientes = 0
        self.suspendida = False
        self.cerrada = False
        self.publicados = 0
        self.ultimo_error: str | None = None
        self._hilo = threading.Thread(target=self._codificar, name="video-jpeg", daemon=True)
        self._hilo.start()

    # --- lado de la visión (no bloquea) ---

    def quiere_cuadro(self) -> bool:
        """¿Vale la pena copiar el cuadro? Hay clientes y no se pasa de fps_max."""
        with self._cond:
            return not self.cerrada and self.clientes > 0 and self._reloj() >= self._proximo

    def _turno(self) -> bool:
        """¿Se acepta un cuadro ahora? (con el candado tomado). Si sí, reserva el turno."""
        if self.cerrada or self.clientes == 0:
            return False
        ahora = self._reloj()
        if ahora < self._proximo:
            return False
        self._proximo = max(self._proximo + self.intervalo, ahora)
        self.suspendida = False  # un cuadro bueno: vuelve a emitir
        return True

    def publicar(self, cuadro, ts: str) -> bool:
        """`cuadro` debe ser una copia propia, ya censurada y sin etiquetas. Solo la deja y vuelve."""
        with self._cond:
            if not self._turno():
                return False
            self._pendiente = (cuadro, ts, self._generacion)
            self._cond.notify_all()
            return True

    def publicar_jpeg(self, jpeg: bytes, ts: str) -> bool:
        """Un JPEG ya hecho (video_falso.py): sale tal cual, sin pasar por el codificador."""
        with self._cond:
            if not self._turno():
                return False
            self._pendiente = None
            self._numero += 1
            self._listo = (self._numero, bytes(jpeg), ts)
            self.publicados += 1
            self._cond.notify_all()
            return True

    def suspender(self, motivo: str | None = None) -> None:
        """Fallo cerrado: descarta lo pendiente y lo que se esté codificando; nada sale hasta otro `publicar`."""
        with self._cond:
            self._generacion += 1
            self._pendiente = None
            self._listo = None
            self.suspendida = True
            if motivo:
                self.ultimo_error = motivo
            self._cond.notify_all()

    def cerrar(self) -> None:
        with self._cond:
            self.cerrada = True
            self._pendiente = self._listo = None
            self._cond.notify_all()
        self._hilo.join(timeout=2)

    def _codificar(self) -> None:
        while True:
            with self._cond:
                self._cond.wait_for(lambda: self.cerrada or self._pendiente is not None)
                if self.cerrada:
                    return
                cuadro, ts, generacion = self._pendiente
                self._pendiente = None
            try:
                jpeg = codificar(cuadro, self.calidad)
            except Exception as e:  # noqa: BLE001 - un JPEG que no se pudo hacer no sale
                self.suspender(f"{type(e).__name__}: {e}")
                continue
            with self._cond:
                if generacion != self._generacion or self.cerrada:
                    continue  # algo falló mientras se codificaba: este cuadro no sale
                self._numero += 1
                self._listo = (self._numero, jpeg, ts)
                self.publicados += 1
                self._cond.notify_all()

    # --- lado de los clientes ---

    def entrar(self) -> int | None:
        """Ocupa un lugar; devuelve el número del último cuadro (solo recibirá los siguientes) o None si no hay lugar."""
        with self._cond:
            if self.cerrada or self.clientes >= self.max_clientes:
                return None
            self.clientes += 1
            return self._numero

    def salir(self) -> None:
        with self._cond:
            self.clientes -= 1

    def esperar(self, visto: int):
        """El cuadro siguiente a `visto` (número, jpeg, ts), o None tras `espera_s` sin cuadros nuevos."""
        with self._cond:
            self._cond.wait_for(lambda: self.cerrada or (self._listo is not None and self._listo[0] > visto),
                                self.espera_s)
            if self.cerrada or self._listo is None or self._listo[0] <= visto:
                return None
            return self._listo


def _cliente_cerro(conexion) -> bool:
    try:
        legible, _, _ = select.select([conexion], [], [], 0)
        return bool(legible) and conexion.recv(1, socket.MSG_PEEK) == b""
    except (OSError, ValueError):
        return True


def _manejador(transmision: Transmision):
    class Manejador(BaseHTTPRequestHandler):
        server_version = "GremtechVideo"
        sys_version = ""
        timeout = TIMEOUT_ESCRITURA_S

        def log_message(self, *_):
            pass  # stdout queda solo para eventos JSONL

        def _simple(self, codigo: int, cuerpo: bytes, tipo: str, extra: dict | None = None) -> None:
            self.send_response(codigo)
            self.send_header("Content-Type", tipo)
            self.send_header("Content-Length", str(len(cuerpo)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            for clave, valor in (extra or {}).items():
                self.send_header(clave, valor)
            self.end_headers()
            self.wfile.write(cuerpo)

        def do_GET(self):  # noqa: N802
            if not HOST_LOCAL.match(self.headers.get("Host", "")):
                return self._simple(403, "Solo acceso local\n".encode(), "text/plain; charset=utf-8")
            ruta = self.path.split("?", 1)[0]
            if ruta == "/":
                return self._simple(200, PAGINA.encode("utf-8"), "text/html; charset=utf-8")
            if ruta == "/video":
                return self._video()
            return self._simple(404, "No existe\n".encode(), "text/plain; charset=utf-8")

        def _video(self) -> None:
            visto = transmision.entrar()
            if visto is None:
                return self._simple(503, f"Máximo {transmision.max_clientes} clientes\n".encode(),
                                    "text/plain; charset=utf-8", {"Retry-After": "5"})
            self.close_connection = True
            try:
                self.send_response(200)
                self.send_header("Content-Type", f"multipart/x-mixed-replace; boundary={LIMITE}")
                self.send_header("Cache-Control", "no-store, no-cache, must-revalidate")
                self.send_header("Pragma", "no-cache")
                self.send_header("X-Content-Type-Options", "nosniff")
                self.send_header("Connection", "close")
                self.end_headers()
                while not transmision.cerrada:
                    listo = transmision.esperar(visto)
                    if listo is None:
                        if _cliente_cerro(self.connection):
                            break  # libera el lugar aunque no salgan cuadros (p. ej., censura detenida)
                        continue
                    visto, jpeg, ts = listo
                    self.wfile.write(parte(jpeg, ts))
            except OSError:
                pass  # el cliente se fue o dejó de leer por más de TIMEOUT_ESCRITURA_S
            finally:
                transmision.salir()

    return Manejador


class _Servidor(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = False  # en Windows permitiría compartir el puerto con otro proceso


class ServidorVideo:
    """Servidor MJPEG en 127.0.0.1. `puerto=0` toma uno libre (pruebas)."""

    def __init__(self, puerto: int = PUERTO, **opciones):
        self.transmision = Transmision(**opciones)
        try:
            self._httpd = _Servidor((HOST, puerto), _manejador(self.transmision))
        except OSError:
            self.transmision.cerrar()
            raise
        self.puerto = self._httpd.server_address[1]
        self._hilo = None

    @property
    def url(self) -> str:
        return f"http://{HOST}:{self.puerto}/video"

    def iniciar(self) -> "ServidorVideo":
        self._hilo = threading.Thread(target=self._httpd.serve_forever, kwargs={"poll_interval": 0.1},
                                      name="video-http", daemon=True)
        self._hilo.start()
        return self

    # Atajos para main.py
    def quiere_cuadro(self) -> bool:
        return self.transmision.quiere_cuadro()

    def publicar(self, cuadro, ts: str) -> bool:
        return self.transmision.publicar(cuadro, ts)

    def suspender(self, motivo: str | None = None) -> None:
        self.transmision.suspender(motivo)

    def detener(self) -> None:
        self.transmision.cerrar()
        if self._hilo:
            self._httpd.shutdown()
        self._httpd.server_close()
