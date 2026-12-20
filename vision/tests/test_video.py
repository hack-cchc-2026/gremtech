"""Video censurado MJPEG (vision/video.py) sin cámara: servidor real en 127.0.0.1 con un puerto libre.

    python -m unittest discover -s vision/tests
"""

import http.client
import socket
import sys
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import censura  # noqa: E402
import main  # noqa: E402
import superposicion  # noqa: E402
import video  # noqa: E402
from qr import LecturaQR  # noqa: E402
from test_cadencia import QR_CASCO, Falso  # noqa: E402
from test_cadencia import proceso as hacer_proceso  # noqa: E402

TS = "2026-12-19T10:00:00.000-03:00"


def esperar(condicion, segundos=3.0) -> bool:
    fin = time.monotonic() + segundos
    while time.monotonic() < fin:
        if condicion():
            return True
        time.sleep(0.01)
    return condicion()


def gris(alto=720, ancho=1280):
    return np.full((alto, ancho, 3), 128, np.uint8)


def con_qr(cuadro, caja=QR_CASCO):
    """Un tablero de 1 px dentro de la caja del QR: pixelado queda casi plano."""
    x1, y1, x2, y2 = (int(v) for v in caja)
    yy, xx = np.mgrid[y1:y2, x1:x2]
    cuadro[y1:y2, x1:x2] = (((yy + xx) % 2) * 255).astype(np.uint8)[:, :, None]
    return cuadro


class Cliente:
    """Cliente de /video sobre un socket crudo: un timeout no lo deja inservible."""

    def __init__(self, puerto, ruta="/video", host=None):
        self.s = socket.create_connection(("127.0.0.1", puerto), timeout=5)
        self.s.sendall(f"GET {ruta} HTTP/1.1\r\nHost: {host or f'127.0.0.1:{puerto}'}\r\n\r\n".encode())
        self.buf = b""
        lineas = self._hasta(b"\r\n\r\n").decode().split("\r\n")
        self.estado = int(lineas[0].split()[1])
        self.cabeceras = {k.strip().lower(): v.strip() for k, v in (linea.split(":", 1) for linea in lineas[1:])}

    def _recibir(self):
        datos = self.s.recv(1 << 16)
        if not datos:
            raise ConnectionError("el servidor cerró")
        self.buf += datos

    def _hasta(self, separador):
        while separador not in self.buf:
            self._recibir()
        antes, self.buf = self.buf.split(separador, 1)
        return antes

    def _bytes(self, n):
        while len(self.buf) < n:
            self._recibir()
        antes, self.buf = self.buf[:n], self.buf[n:]
        return antes

    def parte(self, timeout=3.0):
        self.s.settimeout(timeout)
        self.assert_limite(self._hasta(b"\r\n"))
        cab = self._hasta(b"\r\n\r\n").decode().split("\r\n")
        h = {k.strip().lower(): v.strip() for k, v in (linea.split(":", 1) for linea in cab)}
        jpeg = self._bytes(int(h["content-length"]))
        if self._bytes(2) != b"\r\n":
            raise AssertionError("la parte no termina en CRLF")
        return h, jpeg

    @staticmethod
    def assert_limite(linea):
        if linea != b"--" + video.LIMITE.encode():
            raise AssertionError(f"se esperaba el separador, llegó {linea[:40]!r}")

    def nada(self, segundos=0.4) -> bool:
        """¿No llegó ningún byte en este tiempo?"""
        if self.buf:
            return False
        self.s.settimeout(segundos)
        try:
            self._recibir()
        except (TimeoutError, socket.timeout):
            return True
        return False

    def cerrar(self):
        self.s.close()


class ConServidor(unittest.TestCase):
    opciones = {"fps_max": 1000, "espera_s": 0.05}

    def setUp(self):
        self.srv = video.ServidorVideo(0, **self.opciones).iniciar()
        self.clientes = []

    def tearDown(self):
        for c in self.clientes:
            c.cerrar()
        self.srv.detener()

    def cliente(self, **kw):
        c = Cliente(self.srv.puerto, **kw)
        self.clientes.append(c)
        return c

    def conectar(self, n=1):
        c = self.cliente()
        self.assertEqual(c.estado, 200)
        self.assertTrue(esperar(lambda: self.srv.transmision.clientes >= n))
        return c


class TestServidor(ConServidor):
    def test_escucha_solo_en_loopback(self):
        self.assertEqual(self.srv._httpd.server_address[0], "127.0.0.1")
        self.assertEqual(self.srv.url, f"http://127.0.0.1:{self.srv.puerto}/video")

    def test_entrega_partes_jpeg_validas(self):
        c = self.conectar()
        self.assertEqual(c.cabeceras["content-type"], f"multipart/x-mixed-replace; boundary={video.LIMITE}")
        self.assertIn("no-store", c.cabeceras["cache-control"])
        cuadro = np.zeros((480, 640, 3), np.uint8)
        cuadro[:, :, 1] = np.linspace(0, 255, 640, dtype=np.uint8)
        for i, ts in enumerate([TS, "2026-12-19T10:00:00.067-03:00"]):
            self.assertTrue(self.srv.publicar(cuadro.copy(), ts))
            h, jpeg = c.parte()
            self.assertEqual(h["content-type"], "image/jpeg")
            self.assertEqual(h["x-ts"], ts)
            self.assertEqual(jpeg[:2], b"\xff\xd8")
            self.assertEqual(jpeg[-2:], b"\xff\xd9")
            self.assertEqual(jpeg, video.codificar(cuadro, 75), "calidad 75")
            img = cv2.imdecode(np.frombuffer(jpeg, np.uint8), cv2.IMREAD_COLOR)
            self.assertEqual(img.shape, cuadro.shape)
            self.assertLess(np.abs(img.astype(int) - cuadro).mean(), 3)

    def test_pagina_de_prueba(self):
        conexion = http.client.HTTPConnection("127.0.0.1", self.srv.puerto, timeout=5)
        conexion.request("GET", "/")
        r = conexion.getresponse()
        cuerpo = r.read().decode()
        conexion.close()
        self.assertEqual(r.status, 200)
        self.assertTrue(r.getheader("Content-Type").startswith("text/html"))
        self.assertIn('<img src="/video"', cuerpo)

    def test_host_no_local_se_rechaza(self):
        c = self.cliente(host="ataque.example")
        self.assertEqual(c.estado, 403)
        self.assertEqual(self.srv.transmision.clientes, 0)

    def test_limite_de_clientes(self):
        for i in range(video.MAX_CLIENTES):
            self.conectar(i + 1)
        cuarto = self.cliente()
        self.assertEqual(cuarto.estado, 503)
        self.assertIn("retry-after", cuarto.cabeceras)
        self.assertEqual(self.srv.transmision.clientes, 3)
        # Al irse uno (aunque no salgan cuadros), se libera su lugar.
        self.clientes[0].cerrar()
        self.assertTrue(esperar(lambda: self.srv.transmision.clientes == 2))
        self.assertEqual(self.cliente().estado, 200)

    def test_cliente_lento_no_frena_la_vision(self):
        lento = socket.socket()
        lento.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096)
        lento.connect(("127.0.0.1", self.srv.puerto))
        lento.sendall(f"GET /video HTTP/1.1\r\nHost: 127.0.0.1:{self.srv.puerto}\r\n\r\n".encode())  # y nunca lee
        try:
            rapido = self.conectar(2)
            ruido = np.random.default_rng(1).integers(0, 256, (480, 640, 3), dtype=np.uint8)  # JPEG de ~0,5 MB
            peor = 0.0
            for i in range(30):
                ts = f"2026-12-19T10:00:{i:02d}.000-03:00"
                t0 = time.perf_counter()
                self.assertTrue(self.srv.publicar(ruido.copy(), ts))
                peor = max(peor, time.perf_counter() - t0)
                self.assertEqual(rapido.parte()[0]["x-ts"], ts)  # el rápido recibe todo pese al lento
            self.assertLess(peor, 0.05, "publicar solo deja la copia: no espera a ningún cliente")
        finally:
            lento.close()


class TestLimites(unittest.TestCase):
    def test_maximo_15_fps(self):
        reloj = [0.0]
        t = video.Transmision(reloj=lambda: reloj[0])
        try:
            self.assertFalse(t.publicar(gris(8, 8), TS), "sin clientes no se codifica nada")
            t.entrar()
            aceptados = 0
            for i in range(200):  # 2 s a 100 fps
                reloj[0] = i / 100
                if t.quiere_cuadro():
                    aceptados += t.publicar(gris(8, 8), TS)
                else:
                    self.assertFalse(t.publicar(gris(8, 8), TS))
            self.assertGreaterEqual(aceptados, 29)
            self.assertLessEqual(aceptados, 2 * video.FPS_MAX + 1)
        finally:
            t.cerrar()


class TestCensura(ConServidor):
    def test_un_cuadro_con_etiquetas_nunca_sale(self):
        falso = Falso()
        falso.qr = [LecturaQR("TRAB:W-001", QR_CASCO)]  # persona liberada: dibujar pondría su código
        p = hacer_proceso(falso)
        c = self.conectar()
        cuadro = con_qr(gris())
        resultado, error = main.procesar_cuadro(p, cuadro, self.srv, TS)
        self.assertIsNone(error)
        censurado, detecciones, personas, _, decision, lecturas = resultado
        self.assertEqual(decision.liberadas, 1)
        # Lo único que puede salir: la copia censurada con los trazos genéricos (`superposicion`), sin texto de depuración.
        esperado = main.cuadro_para_video(censurado.copy(), lecturas, getattr(p, "cajas_qr_liberados", ()))
        superposicion.dibujar_terreno(esperado, detecciones, personas, superposicion.MemoriaPeligros(), 0.0)
        esperado = esperado.astype(int)
        # Lo que main hace después: dibujar recuadros, QR, código del trabajador y track sobre `cuadro`.
        main.dibujar(censurado, detecciones, personas, decision, "Z-B", 10.0, True, False, ("TRAB:W-001", time.monotonic()))
        main.dibujar_qr(censurado, lecturas)
        _, jpeg = c.parte()
        img = cv2.imdecode(np.frombuffer(jpeg, np.uint8), cv2.IMREAD_COLOR).astype(int)
        dibujado = censurado.astype(int)
        for zona in [(slice(0, 130), slice(0, 500)),     # textos de arriba (zona, QR leído)
                     (slice(80, 100), slice(200, 640)),  # "#7 W-001 casco:..." sobre la persona
                     (slice(160, 180), slice(270, 400))]:  # texto del QR bajo su recuadro
            self.assertGreater(np.abs(dibujado[zona] - 128).max(), 100, "dibujar sí pintó aquí")
            self.assertGreater(np.abs(dibujado[zona] - esperado[zona]).max(), 100, "el texto de depuración no está en el video")
            self.assertLess(np.abs(img[zona] - esperado[zona]).mean(), 8, "el video trae algo más que los trazos genéricos")
        x1, y1, x2, y2 = (int(v) for v in QR_CASCO)
        self.assertLess(img[y1:y2, x1:x2].std(), 30, "el QR sale pixelado")

    def test_silueta_vieja_no_sale(self):
        p = hacer_proceso(Falso(), seg_cada=2)  # sin QR: la persona va censurada por silueta
        c = self.conectar()
        for n in range(4):
            resultado, error = main.procesar_cuadro(p, gris(), self.srv, f"{TS}#{n}")
            self.assertIsNone(error)
            self.assertTrue(resultado[4].siluetas)
            if n % 2 == 0:
                self.assertEqual(c.parte()[0]["x-ts"], f"{TS}#{n}")
            else:
                self.assertTrue(c.nada(), "con silueta reutilizada se mantiene el último cuadro")
        self.assertEqual(self.srv.transmision.publicados, 2)

    def test_si_la_censura_falla_no_sale_nada(self):
        p = hacer_proceso(Falso())
        c = self.conectar()
        main.procesar_cuadro(p, gris(), self.srv, "bueno-1")
        self.assertEqual(c.parte()[0]["x-ts"], "bueno-1")
        for falla in [mock.patch.object(p.censor, "decidir", side_effect=RuntimeError("censor")),
                      mock.patch.object(censura, "aplicar", side_effect=RuntimeError("pixelado a medias")),
                      mock.patch.object(p.detector, "detectar", side_effect=ValueError("detector"))]:
            with falla:
                for n in range(3):
                    resultado, error = main.procesar_cuadro(p, gris(), self.srv, f"malo-{n}")
                    self.assertIsNone(resultado)
                    self.assertIsNotNone(error)
            self.assertTrue(self.srv.transmision.suspendida)
            self.assertTrue(c.nada())
            # Vuelve a funcionar: sale el siguiente cuadro bueno, nunca uno de los que fallaron.
            main.procesar_cuadro(p, gris(), self.srv, "bueno-2")
            self.assertEqual(c.parte()[0]["x-ts"], "bueno-2")
            self.assertFalse(self.srv.transmision.suspendida)

    def test_la_falla_descarta_el_cuadro_que_se_estaba_codificando(self):
        c = self.conectar()
        entro, soltar = threading.Event(), threading.Event()
        original = video.codificar

        def lento(cuadro, calidad):
            entro.set()
            soltar.wait(2)
            return original(cuadro, calidad)

        with mock.patch.object(video, "codificar", lento):
            self.assertTrue(self.srv.publicar(gris(), "antes-de-la-falla"))
            self.assertTrue(entro.wait(2))
            self.srv.suspender("prueba")
            soltar.set()
            self.assertTrue(c.nada())
        self.assertEqual(self.srv.transmision.publicados, 0)


class TestOpcion(unittest.TestCase):
    BASE = ["--modelo", "m.pt", "--censura", "caja"]

    def test_sin_video_puerto_no_se_abre_ningun_puerto(self):
        args = main.argumentos(self.BASE)
        self.assertIsNone(args.video_puerto)
        with mock.patch.object(video, "ServidorVideo", side_effect=AssertionError("no debía abrirse")), \
                mock.patch.object(video, "_Servidor", side_effect=AssertionError("no debía abrirse")):
            self.assertIsNone(main.servidor_video(args))

    def test_valores_de_la_opcion(self):
        self.assertEqual(main.argumentos(self.BASE + ["--video-puerto"]).video_puerto, 8081)
        self.assertEqual(main.argumentos(self.BASE + ["--video-puerto", "9000"]).video_puerto, 9000)
        with mock.patch("sys.stderr"), self.assertRaises(SystemExit):
            main.argumentos(self.BASE + ["--video-puerto", "0"])

    def test_puerto_ocupado_avisa(self):
        ocupado = video.ServidorVideo(0)
        try:
            args = main.argumentos(self.BASE + ["--video-puerto", str(ocupado.puerto)])
            with self.assertRaises(SystemExit) as e:
                main.servidor_video(args)
            self.assertIn("--video-puerto", str(e.exception))
        finally:
            ocupado.detener()


if __name__ == "__main__":
    unittest.main()
