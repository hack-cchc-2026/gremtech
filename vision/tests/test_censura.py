"""Censura sin modelo ni cámara: cuadros sintéticos y detecciones armadas a mano.

    python -m unittest discover -s vision/tests
"""

import sys
import unittest
from pathlib import Path

import numpy as np

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import censura  # noqa: E402
import qr  # noqa: E402
import reglas  # noqa: E402
from consentimientos import Consentimientos  # noqa: E402
from detector import Deteccion, fusionar  # noqa: E402
from qr import LecturaQR  # noqa: E402

CAJA = (200.0, 100.0, 400.0, 500.0)  # persona de 200x400 px
QR_CASCO = (280.0, 120.0, 320.0, 160.0)  # dentro del tercio superior de CAJA


def cuadro():
    return np.random.default_rng(0).integers(0, 256, (720, 1280, 3), dtype=np.uint8)


def recorte(img, caja):
    x1, y1, x2, y2 = (int(v) for v in caja)
    return img[y1:y2, x1:x2]


class Escena:
    """Una cámara falsa: estado de QR, consentimientos y censor que persisten entre cuadros."""

    def __init__(self, vigentes=("TRAB:W-001",)):
        self.codigos = list(vigentes)
        self.consent = Consentimientos(obtener=lambda: {"codigos": self.codigos})
        self.consent.consultar()
        self.estado = reglas.Estado()
        self.censor = censura.Censor(margen=0.15)

    def cuadro(self, detecciones, t, lecturas=()):
        """Devuelve (original, censurado, decision, personas)."""
        original = cuadro()
        img = original.copy()
        personas_det = [d for d in detecciones if d.clase == "person"]
        self.estado.aplicar_qr(list(lecturas), personas_det, 11, qr.clasificar, t)
        d = self.censor.decidir(detecciones, self.estado.trabajador_por_track, self.estado.qr_visto, self.consent.vigentes(), t)
        censura.pixelar(img, d.cajas)
        personas, _ = reglas.evaluar_personas(detecciones, self.estado, d.liberados, t)
        return original, img, d, personas


class TestCensura(unittest.TestCase):
    def assertPixelada(self, original, img, caja=CAJA):
        self.assertFalse(np.array_equal(recorte(original, caja), recorte(img, caja)), "la persona salió nítida")
        # El margen del 15 % también queda cubierto.
        borde = censura.con_margen(caja, 0.15)
        franja = (borde[0], borde[1], caja[0], caja[3])
        self.assertFalse(np.array_equal(recorte(original, franja), recorte(img, franja)), "el margen salió nítido")

    def assertNitida(self, original, img, caja=CAJA):
        self.assertTrue(np.array_equal(recorte(original, caja), recorte(img, caja)), "la persona salió pixelada")

    def test_persona_sin_qr_sale_pixelada(self):
        e = Escena()
        original, img, d, personas = e.cuadro([Deteccion("person", CAJA, 0.9, track=1)], t=0.0)
        self.assertPixelada(original, img)
        self.assertEqual((d.censuradas, d.liberadas), (1, 0))
        self.assertFalse(personas[0]["consentimiento"])

    def test_persona_sin_track_sale_pixelada(self):
        e = Escena()
        original, img, d, personas = e.cuadro(
            [Deteccion("person", CAJA, 0.9, track=None)], t=0.0, lecturas=[LecturaQR("TRAB:W-001", QR_CASCO)]
        )
        self.assertPixelada(original, img)
        self.assertEqual(d.censuradas, 1)
        self.assertEqual(personas, [])  # sin track no entra al evento

    def test_persona_con_trab_vigente_sale_nitida(self):
        e = Escena()
        original, img, d, personas = e.cuadro(
            [Deteccion("person", CAJA, 0.9, track=7)], t=0.0, lecturas=[LecturaQR("TRAB:W-001", QR_CASCO)]
        )
        self.assertNitida(original, img)
        self.assertTrue(np.array_equal(original, img))
        self.assertEqual((d.censuradas, d.liberadas), (0, 1))
        self.assertEqual((personas[0]["trabajador"], personas[0]["consentimiento"]), ("W-001", True))

    def test_trab_no_vigente_sale_pixelada(self):
        e = Escena(vigentes=["TRAB:W-002"])
        original, img, _, personas = e.cuadro(
            [Deteccion("person", CAJA, 0.9, track=7)], t=0.0, lecturas=[LecturaQR("TRAB:W-001", QR_CASCO)]
        )
        self.assertPixelada(original, img)
        self.assertFalse(personas[0]["consentimiento"])

    def test_al_revocar_vuelve_a_pixelarse(self):
        e = Escena()
        persona = [Deteccion("person", CAJA, 0.9, track=7)]
        qr_trab = [LecturaQR("TRAB:W-001", QR_CASCO)]
        original, img, _, _ = e.cuadro(persona, t=0.0, lecturas=qr_trab)
        self.assertNitida(original, img)

        e.codigos = []  # el prevencionista revoca; la próxima consulta lo trae
        e.consent.consultar()
        original, img, d, personas = e.cuadro(persona, t=0.5, lecturas=qr_trab)
        self.assertPixelada(original, img)
        self.assertEqual(d.liberadas, 0)
        self.assertFalse(personas[0]["consentimiento"])

    def test_recuadro_retenido_sigue_pixelado_1_s(self):
        e = Escena()
        original, img, _, _ = e.cuadro([Deteccion("person", CAJA, 0.9, track=3)], t=0.0)
        self.assertPixelada(original, img)

        original, img, d, _ = e.cuadro([], t=0.9)  # el detector la pierde
        self.assertPixelada(original, img)
        self.assertEqual(d.censuradas, 0)  # el contador cuenta personas visibles

        original, img, _, _ = e.cuadro([], t=1.1)  # pasado 1 s se suelta
        self.assertTrue(np.array_equal(original, img))

    def test_persona_sin_track_tambien_se_retiene(self):
        e = Escena()
        e.cuadro([Deteccion("person", CAJA, 0.9, track=None)], t=0.0)
        original, img, _, _ = e.cuadro([], t=0.5)
        self.assertPixelada(original, img)

    def test_liberada_sin_leer_qr_por_mas_de_3_s_se_censura(self):
        e = Escena()
        persona = [Deteccion("person", CAJA, 0.9, track=7)]
        e.cuadro(persona, t=0.0, lecturas=[LecturaQR("TRAB:W-001", QR_CASCO)])
        original, img, _, _ = e.cuadro(persona, t=2.9)
        self.assertNitida(original, img)
        original, img, _, personas = e.cuadro(persona, t=3.1)
        self.assertPixelada(original, img)
        self.assertFalse(personas[0]["consentimiento"])


class TestConsentimientos(unittest.TestCase):
    def test_sin_backend_usa_el_ejemplo(self):
        def caido():
            raise ConnectionError("sin backend")

        c = Consentimientos(obtener=caido, usar_ejemplo=True)
        self.assertEqual(c.vigentes(), frozenset())  # antes de consultar: todos censurados
        c.consultar()
        self.assertIn("TRAB:W-001", c.vigentes())

    def test_sin_backend_y_sin_opcion_todos_censurados(self):
        def caido():
            raise ConnectionError("sin backend")

        e = Escena()
        e.consent = Consentimientos(obtener=caido)  # sin --consentimientos-ejemplo
        e.consent.consultar()
        self.assertEqual(e.consent.vigentes(), frozenset())
        persona = [Deteccion("person", CAJA, 0.9, track=7)]
        original, img, d, personas = e.cuadro(persona, t=0.0, lecturas=[LecturaQR("TRAB:W-001", QR_CASCO)])
        self.assertFalse(np.array_equal(recorte(original, CAJA), recorte(img, CAJA)))
        self.assertEqual((d.censuradas, d.liberadas, personas[0]["consentimiento"]), (1, 0, False))

    def test_si_el_backend_cae_despues_no_revive_revocados(self):
        respuestas = [{"codigos": ["TRAB:W-009"]}, ConnectionError("cayó")]

        def obtener():
            r = respuestas.pop(0)
            if isinstance(r, Exception):
                raise r
            return r

        c = Consentimientos(obtener=obtener)
        c.consultar()
        c.consultar()
        self.assertEqual(c.vigentes(), frozenset({"TRAB:W-009"}))


class TestFusion(unittest.TestCase):
    def test_persona_que_el_tracker_no_confirma_se_conserva(self):
        crudas = [Deteccion("person", CAJA, 0.9), Deteccion("person", (800, 100, 900, 400), 0.4)]
        seguidas = [Deteccion("person", (202, 101, 401, 498), 0.9, track=5)]
        salida = fusionar(crudas, seguidas)
        self.assertEqual([(d.caja, d.track) for d in salida], [(CAJA, 5), ((800, 100, 900, 400), None)])


if __name__ == "__main__":
    unittest.main()


class TestCajasInvalidas(unittest.TestCase):
    def test_persona_con_nan_se_censura_en_todo_el_cuadro(self):
        from detector import Deteccion, sanear

        nan = float("nan")
        dets = [
            Deteccion("person", (nan, 10.0, 50.0, 90.0), 0.8, track=3),
            Deteccion("chair", (1.0, nan, 5.0, 6.0), 0.5),
            Deteccion("person", (10.0, 10.0, 40.0, 80.0), 0.9, track=4),
        ]
        salida = sanear(dets, 1280, 960)
        self.assertEqual([d.clase for d in salida], ["person", "person"])
        self.assertEqual(salida[0].caja, (0.0, 0.0, 1280.0, 960.0))
        self.assertIsNone(salida[0].track)
        self.assertEqual(salida[1].caja, (10.0, 10.0, 40.0, 80.0))


class TestDilatacionReducida(unittest.TestCase):
    def test_nunca_cubre_menos_que_la_exacta(self):
        import cv2
        from censura import dilatar

        rng = np.random.default_rng(7)
        for k in (8, 16, 34, 47, 80):
            for _ in range(5):
                m = np.zeros((rng.integers(60, 700), rng.integers(60, 500)), np.uint8)
                for _ in range(4):
                    cv2.ellipse(m, (int(rng.integers(0, m.shape[1])), int(rng.integers(0, m.shape[0]))),
                                (int(rng.integers(3, 120)), int(rng.integers(3, 200))), 0, 0, 360, 1, -1)
                exacta = cv2.dilate(m, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k, k))).astype(bool)
                rapida = dilatar(m, k).astype(bool)
                self.assertEqual(rapida.shape, m.shape)
                self.assertFalse((exacta & ~rapida).any(), f"k={k}: quedó un píxel sin cubrir")
