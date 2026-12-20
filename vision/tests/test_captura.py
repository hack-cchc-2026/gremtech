"""Captura desde un archivo de video: bucle para la demo y reproducción a tiempo real."""

import os
import sys
import tempfile
import unittest

import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from captura import Captura  # noqa: E402

CUADROS, FPS = 20, 10


def _video(ruta: str) -> None:
    """Video de 20 cuadros a 10 fps; el cuadro i es gris de nivel 10*i (se reconoce por su brillo)."""
    escritor = cv2.VideoWriter(ruta, cv2.VideoWriter_fourcc(*"MJPG"), FPS, (64, 48))
    for i in range(CUADROS):
        escritor.write(np.full((48, 64, 3), 10 * i, dtype=np.uint8))
    escritor.release()


def _numero(cuadro) -> int:
    return round(float(cuadro.mean()) / 10)


class TestCapturaVideo(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.ruta = os.path.join(self.dir.name, "obra.avi")
        _video(self.ruta)

    def tearDown(self):
        self.dir.cleanup()

    def test_sin_repetir_termina_al_final(self):
        cap = Captura(self.ruta)
        numeros = [_numero(cap.leer()) for _ in range(CUADROS)]
        self.assertEqual(numeros, list(range(CUADROS)))
        self.assertIsNone(cap.leer())
        cap.cerrar()

    def test_repetir_vuelve_al_primer_cuadro(self):
        cap = Captura(self.ruta, repetir=True)
        numeros = [_numero(cap.leer()) for _ in range(CUADROS + 3)]
        self.assertEqual(numeros[CUADROS:], [0, 1, 2])
        self.assertEqual(cap.vueltas, 1)
        cap.cerrar()

    def test_tiempo_real_salta_los_cuadros_atrasados(self):
        reloj = [100.0]
        cap = Captura(self.ruta, tiempo_real=True, reloj=lambda: reloj[0])
        self.assertEqual(_numero(cap.leer()), 0)
        reloj[0] += 1.0  # pasó 1 s: a 10 fps toca el cuadro 10, aunque solo se procesó uno
        self.assertEqual(_numero(cap.leer()), 10)
        reloj[0] += 0.5
        self.assertEqual(_numero(cap.leer()), 15)
        cap.cerrar()

    def test_tiempo_real_y_repetir_reinicia_el_reloj(self):
        reloj = [0.0]
        cap = Captura(self.ruta, repetir=True, tiempo_real=True, reloj=lambda: reloj[0])
        cap.leer()
        reloj[0] += 5.0  # más allá del final (2 s): vuelve al inicio
        self.assertEqual(_numero(cap.leer()), 0)
        self.assertEqual(cap.vueltas, 1)
        cap.cerrar()


if __name__ == "__main__":
    unittest.main()
