"""Censura por silueta con máscaras sintéticas, sin modelos.

    python -m unittest discover -s vision/tests
"""

import sys
import unittest
from pathlib import Path

import cv2
import numpy as np

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import censura  # noqa: E402
from detector import Deteccion  # noqa: E402
from segmentacion import Mascara  # noqa: E402

ALTO, ANCHO = 720, 1280
CAJA = (200.0, 100.0, 400.0, 500.0)  # 200x400 px: kernel de dilatación = max(7, 4 % de 400) = 16 px
CENTRO, EJES = (300, 300), (60, 180)  # silueta elíptica dentro de CAJA (IoU con la caja ~0,42)


def cuadro():
    return np.random.default_rng(1).integers(0, 256, (ALTO, ANCHO, 3), dtype=np.uint8)


def silueta(centro=CENTRO, ejes=EJES):
    m = np.zeros((ALTO, ANCHO), np.uint8)
    cv2.ellipse(m, centro, ejes, 0, 0, 360, 1, -1)
    return Mascara.desde_completa(m.astype(bool))


def censurar(detecciones, mascaras, censor=None, t=0.0, vigentes=frozenset(), trabajadores=None, qr_visto=None):
    censor = censor or censura.Censor(margen=0.15)
    original = cuadro()
    img = original.copy()
    d = censor.decidir(detecciones, trabajadores or {}, qr_visto or {}, vigentes, t, mascaras=mascaras)
    censura.aplicar(img, d)
    return original, img, d


def igual(a, b, x, y, lado=3):
    return np.array_equal(a[y : y + lado, x : x + lado], b[y : y + lado, x : x + lado])


class TestSilueta(unittest.TestCase):
    def test_silueta_pixelada_y_fondo_intacto(self):
        original, img, d = censurar([Deteccion("person", CAJA, 0.9, track=1)], [silueta()])
        self.assertEqual((len(d.siluetas), d.cajas), (1, []))
        self.assertFalse(igual(original, img, 300, 300), "el centro de la silueta quedó nítido")
        self.assertFalse(igual(original, img, 300, 140), "la cabeza de la silueta quedó nítida")
        # Esquina del recuadro, fuera de la silueta: fondo intacto.
        self.assertTrue(igual(original, img, 205, 105, lado=10))
        self.assertTrue(igual(original, img, 385, 485, lado=10))
        # Nada cambia fuera de la silueta dilatada.
        k = censura.kernel_dilatacion(CAJA)
        zona = np.zeros((ALTO, ANCHO), np.uint8)
        cv2.ellipse(zona, CENTRO, (EJES[0] + k, EJES[1] + k), 0, 0, 360, 1, -1)
        cambiado = np.any(original != img, axis=2)
        self.assertFalse(np.any(cambiado & (zona == 0)))

    def test_sin_mascara_se_pixela_el_recuadro_completo(self):
        for mascaras in ([], None, [silueta(centro=(900, 300))]):  # sin máscaras, sin segmentación, máscara de otro
            with self.subTest(mascaras=mascaras):
                original, img, d = censurar([Deteccion("person", CAJA, 0.9, track=1)], mascaras)
                self.assertEqual(len(d.cajas), 1)  # la persona va por recuadro; una máscara ajena queda como silueta aparte
                self.assertFalse(igual(original, img, 205, 105, lado=10), "la esquina del recuadro quedó nítida")
                self.assertFalse(igual(original, img, 175, 300, lado=10), "el margen del 15 % quedó nítido")

    def test_mascara_con_iou_bajo_no_se_usa(self):
        chica = silueta(ejes=(20, 40))  # una mano o un pedazo: IoU con la caja < 0,3
        self.assertLess(chica.iou(CAJA), 0.3)
        _, _, d = censurar([Deteccion("person", CAJA, 0.9, track=1)], [chica])
        self.assertEqual((len(d.cajas), len(d.siluetas)), (1, 1))  # la persona por recuadro; la máscara chica, huérfana, como silueta

    def test_la_dilatacion_cubre_el_borde(self):
        original, img, _ = censurar([Deteccion("person", CAJA, 0.9, track=1)], [silueta()])
        borde_x = CENTRO[0] + EJES[0]  # borde derecho de la silueta en y = 300
        self.assertFalse(igual(original, img, borde_x + 2, 299), "el borde de la silueta quedó nítido")
        self.assertTrue(igual(original, img, borde_x + 30, 299), "la dilatación se pasó del borde")

    def test_kernel_minimo_de_7_px(self):
        self.assertEqual(censura.kernel_dilatacion((0, 0, 20, 50)), 7)
        self.assertEqual(censura.kernel_dilatacion(CAJA), 16)

    def test_recuadro_retenido_se_pixela_completo(self):
        censor = censura.Censor(margen=0.15)
        censurar([Deteccion("person", CAJA, 0.9, track=1)], [silueta()], censor=censor, t=0.0)
        original, img, d = censurar([], [silueta()], censor=censor, t=0.5)  # la persona se perdió
        self.assertEqual(len(d.cajas), 1)  # el retenido va por recuadro; la máscara huérfana, como silueta
        self.assertFalse(igual(original, img, 205, 105, lado=10))

    def test_la_mascara_de_un_liberado_no_pasa_a_su_vecino(self):
        liberado = Deteccion("person", CAJA, 0.9, track=1)
        vecino = Deteccion("person", (250.0, 100.0, 450.0, 500.0), 0.9, track=2)  # se superpone mucho
        self.assertGreaterEqual(silueta().iou(vecino.caja), 0.3)  # sin la regla, el vecino se la llevaría
        # El vecino va primero: así no gana por orden de llegada.
        _, _, d = censurar(
            [vecino, liberado], [silueta()], vigentes=frozenset({"TRAB:W-001"}),
            trabajadores={1: "W-001"}, qr_visto={1: 0.0},
        )
        self.assertEqual(d.liberados, {1})
        self.assertEqual((d.siluetas, len(d.cajas)), ([], 1))  # el vecino, sin máscara propia, va por recuadro

    def test_mascara_sin_deteccion_se_pixela_y_cuenta(self):
        original, img, d = censurar([], [silueta()])  # el segmentador ve a alguien que YOLO-World no
        self.assertEqual((len(d.siluetas), d.cajas, d.censuradas, d.liberadas), (1, [], 1, 0))
        self.assertFalse(igual(original, img, 300, 300))
        self.assertTrue(igual(original, img, 205, 105, lado=10))  # el fondo sigue intacto

    def test_mascara_de_persona_liberada_no_se_pixela(self):
        original, img, d = censurar(
            [Deteccion("person", CAJA, 0.9, track=1)], [silueta()], vigentes=frozenset({"TRAB:W-001"}),
            trabajadores={1: "W-001"}, qr_visto={1: 0.0},
        )
        self.assertEqual((d.siluetas, d.cajas, d.censuradas, d.liberadas), ([], [], 0, 1))
        self.assertTrue(np.array_equal(original, img))

    def test_mascara_extra_junto_a_una_persona_detectada(self):
        _, _, d = censurar([Deteccion("person", CAJA, 0.9, track=1)], [silueta(), silueta(centro=(900, 300))])
        self.assertEqual((len(d.siluetas), d.censuradas), (2, 2))


if __name__ == "__main__":
    unittest.main()
