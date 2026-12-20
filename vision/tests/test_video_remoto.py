"""Video censurado hacia el backend publicado: sube el último cuadro, con empresa y clave."""

import os
import sys
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import empresa  # noqa: E402
import video_remoto  # noqa: E402


class PostFalso:
    def __init__(self, codigo=204):
        self.codigo = codigo
        self.llamadas = []
        self.evento = threading.Event()

    def __call__(self, url, jpeg, cabeceras):
        self.llamadas.append((url, jpeg, dict(cabeceras)))
        self.evento.set()
        return self.codigo


def cuadro(ancho=1280, alto=720):
    img = np.zeros((alto, ancho, 3), dtype=np.uint8)
    img[:, : ancho // 2] = (0, 128, 255)
    return img


class EnvioVideoTest(unittest.TestCase):
    def setUp(self):
        self.empresa_antes = empresa.actual()
        empresa.fijar("EMP-01")

    def tearDown(self):
        empresa.fijar(self.empresa_antes)

    def test_sube_el_cuadro_censurado_con_empresa_y_clave(self):
        post = PostFalso()
        with mock.patch.dict(os.environ, {"GREMTECH_CLAVE_ACCESO": "clave-prueba"}):
            envio = video_remoto.EnvioVideo("casco", backend_url="https://obra.example/", post=post, log=lambda _: None).iniciar()
            try:
                self.assertTrue(envio.quiere_cuadro())
                self.assertTrue(envio.publicar(cuadro(), "2026-12-20T11:00:00.000-03:00"))
                self.assertTrue(post.evento.wait(3))
            finally:
                envio.detener()
        url, jpeg, cabeceras = post.llamadas[0]
        self.assertEqual(url, "https://obra.example/api/video/casco/cuadro")
        self.assertEqual(jpeg[:2], b"\xff\xd8")
        self.assertEqual(cabeceras["Content-Type"], "image/jpeg")
        self.assertEqual(cabeceras["X-Empresa"], "EMP-01")
        self.assertEqual(cabeceras["X-Gremtech-Clave"], "clave-prueba")
        self.assertEqual(cabeceras["X-Ts"], "2026-12-20T11:00:00.000-03:00")
        self.assertEqual(envio.enviados, 1)

    def test_sin_clave_no_manda_la_cabecera(self):
        with mock.patch.dict(os.environ, {}, clear=False):
            os.environ.pop("GREMTECH_CLAVE_ACCESO", None)
            self.assertNotIn("X-Gremtech-Clave", empresa.cabeceras())

    def test_reduce_el_cuadro_ancho_y_respeta_la_proporcion(self):
        chico = video_remoto.reducir(cuadro(1920, 1080), 960)
        self.assertEqual(chico.shape[:2], (540, 960))
        igual = cuadro(640, 360)
        self.assertIs(video_remoto.reducir(igual, 960), igual)

    def test_avisa_si_el_backend_pide_la_clave(self):
        avisos = []
        post = PostFalso(codigo=401)
        envio = video_remoto.EnvioVideo("altura", backend_url="https://obra.example", post=post, log=avisos.append).iniciar()
        try:
            envio.publicar(cuadro(), "ts")
            self.assertTrue(post.evento.wait(3))
            limite = time.monotonic() + 2
            while not avisos and time.monotonic() < limite:
                time.sleep(0.02)
        finally:
            envio.detener()
        self.assertEqual(envio.fallidos, 1)
        self.assertIn("401", avisos[0])
        self.assertIn("GREMTECH_CLAVE_ACCESO", avisos[0])

    def test_suspendido_no_sube_nada(self):
        post = PostFalso()
        envio = video_remoto.EnvioVideo("casco", backend_url="https://obra.example", post=post, log=lambda _: None).iniciar()
        try:
            envio.suspender("censura falló")
            time.sleep(0.2)
        finally:
            envio.detener()
        self.assertEqual(post.llamadas, [])

    def test_varios_hilos_envian_en_paralelo_sin_repetir_cuadros(self):
        """Con un POST lento, tres hilos sacan ~3 veces más cuadros y ninguno sale dos veces."""
        enviados, candado = [], threading.Lock()

        def post_lento(url, jpeg, cabeceras):
            time.sleep(0.3)
            with candado:
                enviados.append(cabeceras["X-Ts"])
            return 204

        envio = video_remoto.EnvioVideo("altura", backend_url="https://obra.example", post=post_lento,
                                        fps_max=30, hilos=3, log=lambda _: None).iniciar()
        try:
            fin = time.monotonic() + 1.8
            n = 0
            while time.monotonic() < fin:
                envio.publicar(cuadro(), f"ts-{n:04d}")
                n += 1
                time.sleep(0.04)
        finally:
            envio.detener()
        self.assertEqual(len(enviados), len(set(enviados)), "un cuadro salió dos veces")
        # un solo hilo daría ~6 envíos en 1,8 s (300 ms cada uno); con tres, bastante más
        self.assertGreaterEqual(len(enviados), 12)

    def test_camara_desconocida(self):
        with self.assertRaises(ValueError):
            video_remoto.EnvioVideo("dron", post=PostFalso())


class ArgumentosTest(unittest.TestCase):
    def test_video_remoto_y_puerto_local_no_van_juntos(self):
        import main

        base = ["--modelo", "m.pt", "--censura", "caja"]
        self.assertEqual(main.argumentos(base + ["--video-remoto", "casco"]).video_remoto, "casco")
        with mock.patch("sys.stderr"), self.assertRaises(SystemExit):
            main.argumentos(base + ["--video-remoto", "casco", "--video-puerto", "8081"])
        with mock.patch("sys.stderr"), self.assertRaises(SystemExit):
            main.argumentos(base + ["--video-remoto", "casco", "--sin-backend"])


if __name__ == "__main__":
    unittest.main()
