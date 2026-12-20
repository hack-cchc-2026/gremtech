"""El QR de una persona liberada se tapa en el video también en los cuadros donde no se leyó."""

import sys
import unittest
from pathlib import Path
from types import SimpleNamespace

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import main  # noqa: E402
from qr import LecturaQR  # noqa: E402


def persona(track, caja):
    return SimpleNamespace(track=track, caja=caja, clase="person")


QR = LecturaQR("TRAB:W-001", (130, 120, 170, 160))  # en el tercio superior de la persona


class TestQrDeLiberados(unittest.TestCase):
    def test_la_caja_sigue_a_la_persona_cuando_se_mueve(self):
        memoria = {}
        main.recordar_qr_en_personas(memoria, [QR], [persona(7, (100, 100, 200, 400))])
        cajas = main.cajas_qr_de_liberados(memoria, [persona(7, (150, 110, 250, 410))], {7})
        self.assertEqual(len(cajas), 1)
        for obtenido, esperado in zip(cajas[0], (180, 130, 220, 170)):
            self.assertAlmostEqual(obtenido, esperado)

    def test_solo_para_liberados_y_se_olvida_al_dejar_de_estarlo(self):
        memoria = {}
        main.recordar_qr_en_personas(memoria, [QR], [persona(7, (100, 100, 200, 400))])
        self.assertEqual(main.cajas_qr_de_liberados(memoria, [persona(7, (100, 100, 200, 400))], set()), [])
        self.assertEqual(memoria, {})

    def test_qr_fuera_de_una_persona_no_se_recuerda(self):
        memoria = {}
        main.recordar_qr_en_personas(memoria, [LecturaQR("ZONA:Z-C", (500, 500, 540, 540))],
                                     [persona(7, (100, 100, 200, 400))])
        self.assertEqual(memoria, {})

    def test_el_video_pixela_la_caja_aunque_no_haya_lectura(self):
        cuadro = np.zeros((480, 640, 3), dtype=np.uint8)
        cuadro[120:160:2, 130:170] = 255  # rayas finas: un QR nítido tiene mucho contraste
        antes = cuadro[120:160, 130:170].std()
        copia = main.cuadro_para_video(cuadro, [], [QR.caja])
        self.assertLess(copia[120:160, 130:170].std(), antes / 2)
        self.assertEqual(cuadro[120:160, 130:170].std(), antes)  # el original no se toca


if __name__ == "__main__":
    unittest.main()
