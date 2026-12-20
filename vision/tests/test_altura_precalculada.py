"""Vista de altura precalculada: genera cuadros censurados y resúmenes; reproduce sin modelos."""

import json
import sys
import tempfile
import unittest
from pathlib import Path

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import altura_precalculada as ap  # noqa: E402
from detector import Deteccion  # noqa: E402

W, H = 320, 240


class DetectorFalso:
    """Una persona de 30 px de alto en la zona Z-A, en todos los cuadros."""

    device = "cpu"

    def __init__(self):
        self.llamadas = 0

    def detectar(self, cuadro):
        self.llamadas += 1
        return [Deteccion("person", (40, 100, 60, 130), 0.9)]


def escribir_video(ruta, n=60, fps=30):
    w = cv2.VideoWriter(str(ruta), cv2.VideoWriter_fourcc(*"mp4v"), fps, (W, H))
    rng = np.random.default_rng(1)
    for _ in range(n):
        w.write(rng.integers(0, 255, (H, W, 3), dtype=np.uint8))  # ruido: la caja pixelada se distingue
    w.release()


def escribir_zonas(ruta):
    Path(ruta).write_text(json.dumps({"ancho": W, "alto": H, "zonas": [
        {"zona": "Z-A", "puntos": [[0, 0], [160, 0], [160, 240], [0, 240]]},
        {"zona": "Z-B", "puntos": [[160, 0], [320, 0], [320, 240], [160, 240]]}]}), encoding="utf-8")


class GenerarTest(unittest.TestCase):
    def test_guarda_cuadros_pixelados_y_resumen_por_zona(self):
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            escribir_video(d / "clip.mp4", n=60, fps=30)
            escribir_zonas(d / "zonas.json")
            detector = DetectorFalso()
            man = ap.generar(d / "clip.mp4", d / "zonas.json", d / "salida", detector, fps_salida=10)
            self.assertEqual(man["cuadros"], 20)  # 60 cuadros a 30 fps, uno de cada tres
            self.assertAlmostEqual(man["fps"], 10.0)
            self.assertEqual(detector.llamadas, 20)
            self.assertEqual(len(list((d / "salida").glob("*.jpg"))), 20)
            # 2 s a 10 fps = ventanas de 20 cuadros: un solo resumen
            self.assertEqual([e["hasta_cuadro"] for e in man["eventos"]], [20])
            za, zb = man["eventos"][0]["zonas"]
            self.assertEqual((za["zona"], za["personas"], za["altura_persona_px"], za["detalle_suficiente"]),
                             ("Z-A", 1, 30, False))
            self.assertEqual((zb["zona"], zb["personas"]), ("Z-B", 0))
            # la persona sale pixelada en el cuadro base; el final lleva además los trazos encima
            base = cv2.imread(str(d / "salida" / "base" / "00000.jpg"))
            self.assertLess(base[100:130, 40:60].astype(float).std(), 40, "la persona no quedó pixelada")
            self.assertGreater(base[0:60, 200:300].astype(float).std(), 45, "lo que no es persona sigue igual")
            final = cv2.imread(str(d / "salida" / "00000.jpg"))
            self.assertGreater(np.abs(final.astype(int) - base.astype(int)).mean(), 1.0, "faltan los trazos")
            self.assertEqual(man["detecciones"][0][0][0], "person")

    def test_recortar_el_tramo_deja_solo_esos_cuadros(self):
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            escribir_video(d / "clip.mp4", n=90, fps=30)  # 3 s
            escribir_zonas(d / "zonas.json")
            man = ap.generar(d / "clip.mp4", d / "zonas.json", d / "salida", DetectorFalso(), fps_salida=10, desde_s=1.0)
            self.assertEqual(man["cuadros"], 20)  # 2 s a 10 fps
            ap.generar(d / "clip.mp4", d / "zonas.json", d / "salida", DetectorFalso(), fps_salida=10, desde_s=2.0)
            self.assertEqual(len(list((d / "salida").glob("*.jpg"))), 10)  # no quedan cuadros de la corrida anterior

    def test_ventana_final_muy_corta_se_une_a_la_anterior(self):
        self.assertEqual(ap._ventanas(45, 20), [(0, 20), (20, 45)])
        self.assertEqual(ap._ventanas(50, 20), [(0, 20), (20, 40), (40, 50)])
        self.assertEqual(ap._ventanas(10, 20), [(0, 10)])

    def test_sin_detector_listo_no_deja_cuadros_sin_censura(self):
        class Roto(DetectorFalso):
            def detectar(self, cuadro):
                raise RuntimeError("falló la detección")

        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            escribir_video(d / "clip.mp4", n=6)
            escribir_zonas(d / "zonas.json")
            with self.assertRaises(RuntimeError):
                ap.generar(d / "clip.mp4", d / "zonas.json", d / "salida", Roto())
            self.assertEqual(list((d / "salida").glob("*.jpg")), [])


class EnvioFalso:
    def __init__(self):
        self.cuadros = []

    def quiere_cuadro(self):
        return True

    def publicar(self, cuadro, ts):
        self.cuadros.append((cuadro, ts))
        return True


class EnviadorFalso:
    def __init__(self):
        self.eventos = []

    def enviar(self, ev):
        self.eventos.append(ev)


class ReproducirTest(unittest.TestCase):
    def manifiesto(self):
        return {"fps": 10.0, "cuadros": 6, "fuente": "x.mp4", "zonas": ["Z-A"], "eventos": [
            {"hasta_cuadro": 3, "zonas": [{"zona": "Z-A", "personas": 2}]},
            {"hasta_cuadro": 6, "zonas": [{"zona": "Z-A", "personas": 5}]}]}

    def test_publica_cada_cuadro_y_manda_un_evento_por_ventana_en_bucle(self):
        envio, enviador, esperas = EnvioFalso(), EnviadorFalso(), []
        t = [0.0]
        n = ap.reproducir(self.manifiesto(), [b"a"] * 6, envio, enviador, "cam-area", vueltas=2,
                          reloj=lambda: t[0], dormir=lambda s: (esperas.append(s), t.__setitem__(0, t[0] + s)),
                          decodificar=lambda jpg: jpg)
        self.assertEqual(n, 12)
        self.assertEqual(len(envio.cuadros), 12)
        self.assertEqual([e["zonas"][0]["personas"] for e in enviador.eventos], [2, 5, 2, 5])
        self.assertTrue(all(e["tipo"] == "area" and e["camara"] == "cam-area" and e["fuente"] == "area"
                            for e in enviador.eventos))
        self.assertAlmostEqual(sum(esperas), 1.1, delta=0.15)  # 2 vueltas de 6 cuadros a 10 fps ~ 1,1 s de pausas

    def test_cargar_pide_generar_primero(self):
        with tempfile.TemporaryDirectory() as d, self.assertRaises(SystemExit):
            ap.cargar(d)


if __name__ == "__main__":
    unittest.main()
