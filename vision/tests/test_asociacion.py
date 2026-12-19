"""Asociación de trabajador a track y envío al backend, sin red ni modelos.

    python -m unittest discover -s vision/tests
"""

import sys
import unittest
from pathlib import Path

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import qr  # noqa: E402
import reglas  # noqa: E402
from detector import Deteccion  # noqa: E402
from enviador import Enviador  # noqa: E402
from qr import LecturaQR  # noqa: E402

A = Deteccion("person", (100, 100, 300, 500), 0.9, track=1)
B = Deteccion("person", (600, 100, 800, 500), 0.9, track=2)
QR_A = LecturaQR("TRAB:W-001", (180, 120, 220, 160))
QR_B = LecturaQR("TRAB:W-001", (680, 120, 720, 160))


def aplicar(estado, lecturas, t, personas=(A, B)):
    estado.ver_tracks([p.track for p in personas], t)
    estado.aplicar_qr(lecturas, list(personas), 11, qr.clasificar, t)


def trabajador(estado, track, t, personas=(A, B)):
    out, _ = reglas.evaluar_personas(list(personas), estado, t=t)
    return next(p["trabajador"] for p in out if p["track"] == track)


class TestAsociacion(unittest.TestCase):
    def test_un_codigo_no_queda_en_dos_tracks(self):
        e = reglas.Estado()
        aplicar(e, [QR_A], 0.0)
        self.assertEqual(trabajador(e, 1, 0.0), "W-001")
        aplicar(e, [QR_B], 1.0)  # el mismo código se lee ahora sobre el track 2
        self.assertEqual((trabajador(e, 1, 1.0), trabajador(e, 2, 1.0)), (None, "W-001"))
        self.assertEqual(list(e.trabajador_por_track), [2])

    def test_trabajador_pasa_a_null_a_los_10_s(self):
        e = reglas.Estado()
        aplicar(e, [QR_A], 0.0)
        self.assertEqual(trabajador(e, 1, 10.0), "W-001")
        self.assertIsNone(trabajador(e, 1, 10.1))
        aplicar(e, [QR_A], 11.0)  # se vuelve a leer
        self.assertEqual(trabajador(e, 1, 11.0), "W-001")

    def test_se_olvidan_los_tracks_que_no_se_ven_hace_mas_de_10_s(self):
        e = reglas.Estado()
        aplicar(e, [QR_A], 0.0)
        aplicar(e, [], 5.0, personas=(B,))  # el track 1 no se ve
        self.assertIn(1, e.trabajador_por_track)
        aplicar(e, [], 10.5, personas=(B,))
        self.assertNotIn(1, e.trabajador_por_track)
        self.assertNotIn(1, e.qr_visto)


class Resp:
    def __init__(self, codigo, texto=""):
        self.status_code, self.text = codigo, texto


class TestEnviador(unittest.TestCase):
    def test_descarta_eventos_viejos_si_el_backend_no_responde(self):
        enviados, estado = [], {"caido": True}

        def post(url, evento):
            if estado["caido"]:
                raise ConnectionError("sin backend")
            enviados.append(evento["n"])
            return Resp(200)

        env = Enviador(post=post)
        env.enviar({"n": 1})
        env._ciclo()  # falla: el 1 queda como pendiente para reintentar
        self.assertFalse(env.conectado)
        env.enviar({"n": 2})  # llega uno más nuevo: el 1 se descarta
        env._ciclo()
        env.enviar({"n": 3})
        env.enviar({"n": 4})  # el 3 se descarta sin haberse intentado
        estado["caido"] = False
        env._ciclo()
        env._ciclo()  # ya no queda nada pendiente
        self.assertEqual(enviados, [4])
        self.assertTrue(env.conectado)
        self.assertGreaterEqual(env.descartados, 3)

    def test_reintenta_el_mas_reciente_tras_un_fallo(self):
        enviados, estado = [], {"caido": True}

        def post(url, evento):
            if estado["caido"]:
                raise TimeoutError()
            enviados.append(evento["n"])
            return Resp(201)

        env = Enviador(post=post)
        env.enviar({"n": 1})
        env._ciclo()
        estado["caido"] = False
        env._ciclo()  # sin eventos nuevos: reintenta el último
        self.assertEqual(enviados, [1])

    def test_4xx_muestra_el_cuerpo_una_sola_vez_y_no_reintenta(self):
        llamadas = []

        def post(url, evento):
            llamadas.append(evento)
            return Resp(400, '{"error": "campo desconocido"}')

        env = Enviador(post=post)
        import contextlib
        import io

        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            for n in range(3):
                env.enviar({"n": n})
                env._ciclo()
        self.assertEqual(len(llamadas), 3)  # no reintenta el rechazado
        self.assertEqual(err.getvalue().count("campo desconocido"), 1)
        self.assertTrue(env.conectado)


if __name__ == "__main__":
    unittest.main()
