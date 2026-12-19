"""Video falso (vision/video_falso.py): sin modelos ni cámara, solo librería estándar.

    python -m unittest discover -s vision/tests
"""

import http.client
import subprocess
import sys
import time
import unittest
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import video  # noqa: E402
import video_falso  # noqa: E402
from test_video import Cliente, esperar  # noqa: E402

VISION = Path(__file__).resolve().parents[1]


class TestVideoFalso(unittest.TestCase):
    def setUp(self):
        self.falso = video_falso.VideoFalso(0).iniciar()
        self.puerto = self.falso.servidor.puerto
        self.clientes = []

    def tearDown(self):
        for c in self.clientes:
            c.cerrar()
        self.falso.detener()

    def cliente(self, **kw):
        c = Cliente(self.puerto, **kw)
        self.clientes.append(c)
        return c

    def test_entrega_partes_jpeg_validas_con_x_ts(self):
        self.assertEqual(len(self.falso.cuadros), 10)
        c = self.cliente()
        self.assertEqual(c.estado, 200)
        self.assertEqual(c.cabeceras["content-type"], f"multipart/x-mixed-replace; boundary={video.LIMITE}")
        self.assertIn("no-store", c.cabeceras["cache-control"])
        t0, marcas = time.monotonic(), []
        for _ in range(12):
            h, jpeg = c.parte()
            self.assertEqual(h["content-type"], "image/jpeg")
            self.assertEqual(int(h["content-length"]), len(jpeg))
            self.assertTrue(jpeg.startswith(b"\xff\xd8") and jpeg.endswith(b"\xff\xd9"))
            self.assertIn(jpeg, self.falso.cuadros)
            ts = datetime.fromisoformat(h["x-ts"])
            self.assertIsNotNone(ts.utcoffset(), "X-Ts lleva zona horaria")
            marcas.append(ts)
        duracion = time.monotonic() - t0
        self.assertEqual(marcas, sorted(marcas), "X-Ts avanza")
        self.assertTrue(0.7 <= duracion <= 2.0, f"12 partes a 10 fps tardaron {duracion:.2f} s")

    def test_host_no_local_y_pagina_de_prueba(self):
        self.assertEqual(self.cliente(host="ataque.example").estado, 403)
        conexion = http.client.HTTPConnection("127.0.0.1", self.puerto, timeout=5)
        conexion.request("GET", "/")
        r = conexion.getresponse()
        self.assertEqual(r.status, 200)
        self.assertIn('<img src="/video"', r.read().decode())
        conexion.close()

    def test_el_cuadro_sigue_la_decima_del_reloj(self):
        self.assertEqual(video_falso.indice(1000.0, 10), 0)
        self.assertEqual(video_falso.indice(1000.35, 10), 3)
        self.assertEqual(video_falso.indice(1000.99, 10), 9)

    def test_sin_clientes_no_se_publica(self):
        time.sleep(0.3)
        self.assertEqual(self.falso.servidor.transmision.publicados, 0)
        self.cliente()
        self.assertTrue(esperar(lambda: self.falso.servidor.transmision.publicados > 0))


class TestSoloLibreriaEstandar(unittest.TestCase):
    def test_corre_sin_opencv_numpy_ni_pillow(self):
        codigo = r"""
import socket, sys
for m in ("cv2", "numpy", "PIL"):
    sys.modules[m] = None  # cualquier import de estos falla
sys.path.insert(0, sys.argv[1])
import video_falso
f = video_falso.VideoFalso(0).iniciar()
s = socket.create_connection(("127.0.0.1", f.servidor.puerto), timeout=5)
s.sendall(f"GET /video HTTP/1.1\r\nHost: 127.0.0.1:{f.servidor.puerto}\r\n\r\n".encode())
datos = b""
while b"\xff\xd9" not in datos:
    datos += s.recv(65536)
s.close(); f.detener()
assert b"X-Ts: " in datos and b"\xff\xd8" in datos
print("ok")
"""
        r = subprocess.run([sys.executable, "-c", codigo, str(VISION)], capture_output=True, text=True, timeout=60)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(r.stdout.strip(), "ok")


if __name__ == "__main__":
    unittest.main()
