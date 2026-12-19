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


class CapturadorFalso:
    """Registra lo que se pide; `ocupado` simula el hilo de profundidad trabajando."""

    def __init__(self):
        self.pedidos = []
        self.ocupado = False

    def pedir(self, cuadro_censurado, peligros, zona, fuente):
        # Registra todo, también un pedido vacío: así la prueba ve si `intentar` lo intentó.
        self.pedidos.append((zona, [p["codigo"] for p in peligros]))
        return not self.ocupado


SILLA = Det("chair", (100.0, 200.0, 180.0, 330.0), 0.8)


class TestEscenaSinPeligroQueDesaparece(unittest.TestCase):
    """El bug de escena_2026-12-19T042824: se disparó y en el cuadro permitido ya no estaba la silla."""

    def correr(self, d, cap, desde, hasta, con_silla, permitido=lambda t: True, conf=0.8):
        """Cuadros cada 0,1 s en [desde, hasta]; devuelve los códigos pedidos en cada cuadro que pidió."""
        pedidos = []
        for i in range(round((hasta - desde) * 10) + 1):
            t = round(desde + i / 10, 2)
            dets = [Det("chair", SILLA.caja, conf)] if con_silla(t) else []
            r = escena.intentar(d, cap, "Z-B", escena.peligros_de(dets), permitido(t), cuadro(), "webcam", t)
            if r:
                pedidos.append((t, r))
        return pedidos

    def test_si_el_cuadro_permitido_no_trae_el_peligro_no_hay_escena(self):
        d, cap = escena.Disparador(espera_s=3, repetir_s=120), CapturadorFalso()
        # 3 s viendo la silla; el cuadro que dispara (t=3,0) no es permitido y desde t=3,1 ya no se ve.
        self.correr(d, cap, 0, 3.0, con_silla=lambda t: True, permitido=lambda t: t < 3.0)
        pedidos = self.correr(d, cap, 3.1, 8.0, con_silla=lambda t: False)
        self.assertEqual((pedidos, cap.pedidos), ([], []))

    def test_descartar_no_consume_los_2_min(self):
        d, cap = escena.Disparador(espera_s=3, repetir_s=120), CapturadorFalso()
        self.correr(d, cap, 0, 3.0, con_silla=lambda t: t < 3.0)
        self.correr(d, cap, 3.1, 8.0, con_silla=lambda t: False)
        # Vuelve a verse: dispara tras otros 3 s seguidos, no tras 2 min.
        pedidos = self.correr(d, cap, 10.0, 13.5, con_silla=lambda t: True)
        self.assertEqual(pedidos, [(13.0, ["silla"])])

    def test_si_reaparece_dentro_de_2_s_si_hay_escena_y_trae_el_peligro(self):
        d, cap = escena.Disparador(espera_s=3, repetir_s=120), CapturadorFalso()
        self.correr(d, cap, 0, 3.0, con_silla=lambda t: True, permitido=lambda t: t < 3.0)
        # Falta desde t=3,1 y reaparece a t=4,9: 1,8 s después (más que el olvido de 1,5 s, menos que 2 s).
        pedidos = self.correr(d, cap, 3.1, 6.0, con_silla=lambda t: t >= 4.9)
        self.assertEqual(pedidos, [(4.9, ["silla"])])
        self.assertEqual(cap.pedidos, [("Z-B", ["silla"])])

    def test_con_dos_peligros_va_solo_el_que_esta(self):
        d, cap = escena.Disparador(espera_s=0, repetir_s=120), CapturadorFalso()
        escalera = Det("ladder", (300.0, 100.0, 380.0, 330.0), 0.8)
        escena.intentar(d, cap, "Z-B", escena.peligros_de([SILLA, escalera]), False, cuadro(), "webcam", 0.0)
        r = escena.intentar(d, cap, "Z-B", escena.peligros_de([SILLA]), True, cuadro(), "webcam", 0.1)
        self.assertEqual(r, ["silla"])  # la escalera queda reintentándose aparte
        r = escena.intentar(d, cap, "Z-B", escena.peligros_de([SILLA, escalera]), True, cuadro(), "webcam", 0.2)
        self.assertEqual(r, ["escalera"])

    def test_confianza_bajo_el_minimo_no_dispara(self):
        d, cap = escena.Disparador(espera_s=3, repetir_s=120), CapturadorFalso()
        pedidos = self.correr(d, cap, 0, 6.0, con_silla=lambda t: True, conf=0.3)
        self.assertEqual((pedidos, cap.pedidos), ([], []))
        self.assertEqual(escena.peligros_de([Det("chair", SILLA.caja, 0.3)]), [])
        self.assertEqual(len(escena.peligros_de([Det("chair", SILLA.caja, escena.CONF_ESCENA)])), 1)

    def test_confianza_minima_es_0_4(self):
        self.assertEqual(escena.CONF_ESCENA, 0.4)

    def test_el_capturador_nunca_guarda_una_escena_sin_peligros(self):
        with tempfile.TemporaryDirectory() as carpeta:
            enviados = []
            c = escena.Capturador(profundidad_falsa, backend_url="http://x", carpeta=carpeta,
                                  post=lambda url, e: enviados.append(e) or Respuesta(201))
            self.assertFalse(c.pedir(cuadro(), [], "Z-B", "webcam"))
            self.assertFalse(c.procesar_pendiente())
            self.assertEqual((enviados, list(Path(carpeta).iterdir()), c.hechas), ([], [], 0))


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

    def test_la_escena_lleva_la_camara_de_main(self):
        enviados = []
        c, _ = self.hacer(lambda url, e: enviados.append(e) or Respuesta(201), camara="cam-02")
        c.pedir(cuadro(), self.peligros(), "Z-B", "webcam")
        c.procesar_pendiente()
        self.assertEqual(enviados[0]["camara"], "cam-02")  # como el evento con --camara cam-02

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
