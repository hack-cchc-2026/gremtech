"""Escena de peligro (contrato v1.3): cuándo capturar, qué trae y qué pasa si el backend falla.

Corre sin modelo ni cámara (la profundidad es falsa):
    python -m unittest discover -s vision/tests
"""

import base64
import json
import sys
import tempfile
import unittest
from pathlib import Path

import cv2
import numpy as np

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import escena  # noqa: E402

EJEMPLO = json.loads((VISION.parent / "docs" / "ejemplos" / "escena.json").read_text(encoding="utf-8"))
OPCIONALES = {"es_ejemplo"}  # solo lo lleva el ejemplo; visión no lo envía


class Det:
    def __init__(self, clase, caja, conf=0.5):
        self.clase, self.caja, self.conf, self.track = clase, caja, conf, None


def profundidad_falsa(bgr):
    """Más cerca abajo: un degradado vertical, como un piso."""
    alto, ancho = bgr.shape[:2]
    return np.tile(np.linspace(0.1, 1.0, alto, dtype=np.float32)[:, None], (1, ancho))


def cuadro(alto=360, ancho=640):
    c = np.zeros((alto, ancho, 3), np.uint8)
    c[:] = (40, 90, 160)
    return c


class Respuesta:
    def __init__(self, codigo, texto=""):
        self.status_code, self.text = codigo, texto


class TestDisparador(unittest.TestCase):
    def test_sin_zona_no_captura(self):
        d = escena.Disparador()
        self.assertEqual(d.evaluar(None, ["silla"], 0), [])
        self.assertEqual(d.evaluar(None, ["silla"], 10), [])

    def test_espera_seguida_y_captura_una_vez(self):
        d = escena.Disparador(espera_s=3, repetir_s=120)
        self.assertEqual(d.evaluar("Z-B", ["silla"], 0), [])
        self.assertEqual(d.evaluar("Z-B", ["silla"], 2.9), [])
        self.assertEqual(d.evaluar("Z-B", ["silla"], 3.0), ["silla"])
        self.assertEqual(d.evaluar("Z-B", ["silla"], 4.0), [])  # ya capturada
        self.assertEqual(d.evaluar("Z-B", ["silla"], 100), [])
        self.assertEqual(d.evaluar("Z-B", ["silla"], 124), ["silla"])  # pasaron 2 min

    def test_un_parpadeo_no_reinicia_la_espera(self):
        d = escena.Disparador(espera_s=3, olvido_s=1.5)
        d.evaluar("Z-B", ["silla"], 0)
        d.evaluar("Z-B", [], 1.0)  # el detector la perdió un instante
        self.assertEqual(d.evaluar("Z-B", ["silla"], 3.0), ["silla"])

    def test_si_desaparece_mucho_rato_se_reinicia(self):
        d = escena.Disparador(espera_s=3, olvido_s=1.5)
        d.evaluar("Z-B", ["silla"], 0)
        d.evaluar("Z-B", [], 2.0)  # más que el olvido
        self.assertEqual(d.evaluar("Z-B", ["silla"], 3.0), [])
        self.assertEqual(d.evaluar("Z-B", ["silla"], 6.0), ["silla"])

    def test_solo_silla_y_escalera(self):
        d = escena.Disparador(espera_s=0)
        self.assertEqual(d.evaluar("Z-B", ["material_desordenado"], 0), [])
        self.assertEqual(d.evaluar("Z-B", ["escalera", "silla"], 1), ["escalera", "silla"])

    def test_cambiar_de_zona_no_arrastra_la_espera(self):
        d = escena.Disparador(espera_s=3)
        d.evaluar("Z-A", ["silla"], 0)
        self.assertEqual(d.evaluar("Z-B", ["silla"], 3.0), [])

    def test_cancelar_permite_reintentar(self):
        d = escena.Disparador(espera_s=0, repetir_s=120)
        self.assertEqual(d.evaluar("Z-B", ["silla"], 0), ["silla"])
        self.assertEqual(d.evaluar("Z-B", ["silla"], 1), [])
        d.cancelar("Z-B", ["silla"])
        self.assertEqual(d.evaluar("Z-B", ["silla"], 2), ["silla"])


class TestConstruir(unittest.TestCase):
    def setUp(self):
        self.peligros = escena.peligros_de([Det("chair", (10.04, 20.0, 110.0, 200.0), 0.584), Det("person", (0, 0, 5, 5)), Det("ladder", (300, 40, 380, 350))])
        self.e = escena.construir(cuadro(), self.peligros, "Z-B", "webcam", profundidad_falsa)

    def test_peligros_solo_silla_y_escalera_con_codigo_del_contrato(self):
        self.assertEqual([p["codigo"] for p in self.peligros], ["silla", "escalera"])
        self.assertEqual(self.peligros[0], {"codigo": "silla", "confianza": 0.58, "caja": [10.0, 20.0, 110.0, 200.0]})

    def test_claves_como_el_ejemplo(self):
        self.assertEqual(set(self.e), set(EJEMPLO) - OPCIONALES)

    def test_valores_fijos(self):
        self.assertEqual((self.e["tipo"], self.e["zona"], self.e["fuente"], self.e["ilustrativa"]), ("escena", "Z-B", "webcam", True))
        self.assertEqual((self.e["ancho"], self.e["alto"]), (640, 360))

    def test_imagenes_decodifican_y_tienen_el_tamaño_dicho(self):
        fondo = cv2.imdecode(np.frombuffer(base64.b64decode(self.e["fondo_jpg"]), np.uint8), cv2.IMREAD_COLOR)
        prof = cv2.imdecode(np.frombuffer(base64.b64decode(self.e["profundidad_png"]), np.uint8), cv2.IMREAD_UNCHANGED)
        self.assertEqual(fondo.shape[:2], (360, 640))
        self.assertEqual(prof.shape, (self.e["profundidad_alto"], self.e["profundidad_ancho"]))
        self.assertEqual(prof.dtype, np.uint8)
        self.assertGreater(int(prof[-1, 0]), int(prof[0, 0]))  # abajo más cerca que arriba

    def test_sin_prefijo_data_url(self):
        self.assertFalse(self.e["fondo_jpg"].startswith("data:"))

    def test_serializa_a_json(self):
        json.dumps(self.e)


class TestCapturador(unittest.TestCase):
    def hacer(self, post, **kw):
        fallos = []
        c = escena.Capturador(profundidad_falsa, backend_url="http://x", post=post, al_fallar=lambda z, cs: fallos.append((z, cs)), **kw)
        return c, fallos

    def peligros(self):
        return [{"codigo": "silla", "confianza": 0.6, "caja": [1.0, 2.0, 3.0, 4.0]}]

    def test_envia_a_api_escenas(self):
        enviados = []
        c, fallos = self.hacer(lambda url, e: enviados.append((url, e)) or Respuesta(201))
        self.assertTrue(c.pedir(cuadro(), self.peligros(), "Z-B", "webcam"))
        self.assertTrue(c.procesar_pendiente())
        self.assertEqual(enviados[0][0], "http://x/api/escenas")
        self.assertEqual(enviados[0][1]["zona"], "Z-B")
        self.assertEqual((c.hechas, fallos), (1, []))

    def test_copia_el_cuadro_al_pedir(self):
        enviados = []
        c, _ = self.hacer(lambda url, e: enviados.append(e) or Respuesta(201))
        original = cuadro()
        c.pedir(original, self.peligros(), "Z-B", "webcam")
        original[:] = 255  # el bucle sigue y pisa el arreglo
        c.procesar_pendiente()
        fondo = cv2.imdecode(np.frombuffer(base64.b64decode(enviados[0]["fondo_jpg"]), np.uint8), cv2.IMREAD_COLOR)
        self.assertLess(int(fondo.mean()), 200)

    def test_ocupado_descarta_el_nuevo(self):
        c, _ = self.hacer(lambda url, e: Respuesta(201))
        self.assertTrue(c.pedir(cuadro(), self.peligros(), "Z-B", "webcam"))
        self.assertFalse(c.pedir(cuadro(), self.peligros(), "Z-B", "webcam"))
        self.assertEqual(c.omitidas, 1)

    def test_backend_sin_la_ruta_avisa_una_vez_y_permite_reintentar(self):
        c, fallos = self.hacer(lambda url, e: Respuesta(404))
        for _ in range(3):
            c.pedir(cuadro(), self.peligros(), "Z-B", "webcam")
            c.procesar_pendiente()
        self.assertEqual(len(fallos), 3)
        self.assertEqual(c._avisos, {"sin_ruta"})
        self.assertEqual(c.hechas, 0)

    def test_backend_caido_permite_reintentar(self):
        def post(url, e):
            raise ConnectionError("sin red")

        c, fallos = self.hacer(post)
        c.pedir(cuadro(), self.peligros(), "Z-B", "webcam")
        c.procesar_pendiente()
        self.assertEqual(fallos, [("Z-B", ["silla"])])

    def test_rechazo_400_no_reintenta(self):
        c, fallos = self.hacer(lambda url, e: Respuesta(400, "zona obligatoria"))
        c.pedir(cuadro(), self.peligros(), "Z-B", "webcam")
        c.procesar_pendiente()
        self.assertEqual(fallos, [])
        self.assertIn("400", c.ultimo_error)

    def test_falla_la_profundidad(self):
        def mala(bgr):
            raise RuntimeError("sin modelo")

        c = escena.Capturador(mala, backend_url="http://x", post=lambda u, e: Respuesta(201), enviar=True)
        c.pedir(cuadro(), self.peligros(), "Z-B", "webcam")
        c.procesar_pendiente()
        self.assertEqual(c.hechas, 0)
        self.assertIn("RuntimeError", c.ultimo_error)

    def test_guarda_copia_en_carpeta_sin_enviar(self):
        with tempfile.TemporaryDirectory() as tmp:
            c, _ = self.hacer(lambda u, e: self.fail("no debe enviar"), carpeta=tmp, enviar=False)
            c.pedir(cuadro(), self.peligros(), "Z-B", "webcam")
            c.procesar_pendiente()
            archivos = list(Path(tmp).glob("escena_*_Z-B.json"))
            self.assertEqual(len(archivos), 1)
            self.assertEqual(json.loads(archivos[0].read_text(encoding="utf-8"))["tipo"], "escena")


if __name__ == "__main__":
    unittest.main()
