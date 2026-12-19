"""--seg-cada y --qr-cada sin modelos: detector, segmentador y lector falsos.

    python -m unittest discover -s vision/tests
"""

import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import censura  # noqa: E402
import main  # noqa: E402
from consentimientos import Consentimientos  # noqa: E402
from detector import Deteccion  # noqa: E402
from qr import LecturaQR  # noqa: E402
from segmentacion import Mascara  # noqa: E402

CAJA = (200.0, 100.0, 400.0, 500.0)
QR_CASCO = (280.0, 120.0, 320.0, 160.0)


def mascara_de(caja):
    x1, y1, x2, y2 = (int(v) for v in caja)
    return Mascara(x1, y1, np.ones((y2 - y1, x2 - x1), bool), (y2 - y1) * (x2 - x1))


class Cuenta:
    def __init__(self, resultado):
        self.resultado = resultado
        self.llamadas = 0

    def __call__(self, *_):
        self.llamadas += 1
        return self.resultado() if callable(self.resultado) else self.resultado


class Falso:
    """Detector, segmentador y lector en uno: devuelven lo que `escena` diga en cada cuadro."""

    def __init__(self):
        self.caja = CAJA
        self.qr = []
        self.hay_seg = True
        self.hay_persona = True  # False: YOLO-World no ve a nadie
        self.mascaras_extra = []
        self.seg = Cuenta(lambda: ([mascara_de(self.caja)] if self.hay_seg else []) + self.mascaras_extra)
        self.lectura = Cuenta(lambda: list(self.qr))

    def detectar(self, cuadro):
        return [Deteccion("person", self.caja, 0.9, track=7)] if self.hay_persona else []

    def mascaras(self, cuadro):
        return self.seg()

    def leer(self, cuadro):
        return self.lectura()


def proceso(falso, seg_cada=1, qr_cada=1, vigentes=("TRAB:W-001",)):
    consent = Consentimientos(obtener=lambda: {"codigos": list(vigentes)})
    consent.consultar()
    p = main.Proceso(falso, consent, censura.Censor(), falso, seg_cada, qr_cada)
    p.lector = falso
    return p


def cuadro():
    return np.random.default_rng(0).integers(0, 256, (720, 1280, 3), dtype=np.uint8)


def correr(p, n):
    for _ in range(n):
        original = cuadro()
        img = original.copy()
        salida = p.procesar(img)
        yield original, img, salida[4]


class TestSegCada(unittest.TestCase):
    def test_segmenta_solo_cada_n_cuadros(self):
        f = Falso()
        list(correr(proceso(f, seg_cada=3), 7))
        self.assertEqual(f.seg.llamadas, 3)  # cuadros 0, 3 y 6

    def test_silueta_anterior_si_calza_se_reutiliza(self):
        f = Falso()
        p = proceso(f, seg_cada=2)
        (_, _, d0), (_, _, d1) = correr(p, 2)
        self.assertEqual(len(d0.siluetas), 1)
        self.assertEqual((len(d1.siluetas), len(d1.cajas)), (1, 0))
        self.assertEqual(f.seg.llamadas, 1)

    def test_silueta_anterior_que_ya_no_calza_cae_a_recuadro_completo(self):
        f = Falso()
        p = proceso(f, seg_cada=2)
        list(correr(p, 1))
        f.caja = (600.0, 100.0, 800.0, 500.0)  # la persona se movió: IoU con la silueta vieja = 0
        original, img, d = next(correr(p, 1))
        self.assertEqual(f.seg.llamadas, 1)
        self.assertEqual(len(d.cajas), 1)  # su recuadro completo, con margen
        self.assertEqual(d.censuradas, 1)
        x1, y1, x2, y2 = (int(v) for v in f.caja)
        self.assertFalse(np.array_equal(original[y1:y2, x1:x2], img[y1:y2, x1:x2]))

    def test_la_silueta_vieja_sola_no_cuenta_como_persona(self):
        f = Falso()
        p = proceso(f, seg_cada=2)
        list(correr(p, 1))
        f.caja = (600.0, 100.0, 800.0, 500.0)
        _, img, d = next(correr(p, 1))
        self.assertEqual(d.censuradas, 1)  # no 2: la máscara vieja es huérfana y no se suma
        antes = cuadro()
        self.assertFalse(np.array_equal(antes[100:500, 200:400], img[100:500, 200:400]))  # pero se pixela

    def test_si_la_segmentacion_fallo_los_cuadros_siguientes_van_por_recuadro(self):
        f = Falso()
        f.seg = Cuenta(lambda: (_ for _ in ()).throw(RuntimeError("falla")))
        p = proceso(f, seg_cada=2)
        _, _, d0 = next(correr(p, 1))
        _, _, d1 = next(correr(p, 1))
        self.assertEqual((len(d0.cajas), len(d0.siluetas)), (1, 0))
        self.assertEqual((len(d1.cajas), len(d1.siluetas)), (1, 0))

    def test_la_censura_nunca_se_salta(self):
        f = Falso()
        p = proceso(f, seg_cada=5)
        for original, img, d in correr(p, 10):
            self.assertEqual(d.censuradas, 1)
            self.assertFalse(np.array_equal(original[100:500, 200:400], img[100:500, 200:400]))


class TestEscenaConSegCada(unittest.TestCase):
    def test_solo_con_silueta_nueva_o_recuadros_completos(self):
        f = Falso()
        p = proceso(f, seg_cada=2)
        _, _, d0 = next(correr(p, 1))
        self.assertTrue(main.escena_permitida(p, d0))  # silueta de este cuadro
        _, _, d1 = next(correr(p, 1))
        self.assertEqual(len(d1.siluetas), 1)
        self.assertFalse(main.escena_permitida(p, d1))  # silueta del cuadro anterior: no se captura

    def test_con_recuadros_completos_se_captura_aunque_la_silueta_sea_vieja(self):
        f = Falso()
        p = proceso(f, seg_cada=2)
        next(correr(p, 1))
        f.caja = (600.0, 100.0, 800.0, 500.0)
        f.hay_seg = False
        # Silueta vieja de otro lugar: queda como huérfana y sigue en `siluetas`: no se captura.
        _, _, d = next(correr(p, 1))
        self.assertFalse(main.escena_permitida(p, d))
        _, _, d = next(correr(p, 1))  # segmentación nueva, sin siluetas viejas
        self.assertTrue(main.escena_permitida(p, d))


class TestSegmentarSiempre(unittest.TestCase):
    def test_silueta_sin_deteccion_de_yolo_world_sale_pixelada(self):
        f = Falso()
        f.hay_persona = False  # YOLO-World no ve a nadie, el segmentador sí
        p = proceso(f)
        original, img, d = next(correr(p, 1))
        self.assertEqual(f.seg.llamadas, 1)
        self.assertEqual((d.censuradas, len(d.siluetas)), (1, 1))
        x1, y1, x2, y2 = (int(v) for v in CAJA)
        self.assertFalse(np.array_equal(original[y1:y2, x1:x2], img[y1:y2, x1:x2]))
        # El cuadro que recibiría una escena es este mismo, ya pixelado, y se permite capturarlo.
        self.assertTrue(main.escena_permitida(p, d))

    def test_con_seg_cada_2_el_cuadro_intermedio_sigue_pixelado_y_no_apto_para_escena(self):
        f = Falso()
        f.hay_persona = False
        p = proceso(f, seg_cada=2)
        next(correr(p, 1))
        original, img, d = next(correr(p, 1))
        self.assertEqual(f.seg.llamadas, 1)
        x1, y1, x2, y2 = (int(v) for v in CAJA)
        self.assertFalse(np.array_equal(original[y1:y2, x1:x2], img[y1:y2, x1:x2]))
        self.assertFalse(main.escena_permitida(p, d))

    def test_la_silueta_de_la_persona_liberada_no_se_pixela_pero_otra_si(self):
        f = Falso()
        f.qr = [LecturaQR("TRAB:W-001", QR_CASCO)]
        otra = (700.0, 100.0, 900.0, 500.0)
        f.mascaras_extra = [mascara_de(otra)]
        original, img, d = next(correr(proceso(f), 1))
        self.assertEqual((d.liberadas, d.censuradas), (1, 1))
        x1, y1, x2, y2 = (int(v) for v in CAJA)
        self.assertTrue(np.array_equal(original[y1:y2, x1:x2], img[y1:y2, x1:x2]))
        x1, y1, x2, y2 = (int(v) for v in otra)
        self.assertFalse(np.array_equal(original[y1:y2, x1:x2], img[y1:y2, x1:x2]))


class TestZonaInicial(unittest.TestCase):
    ARGS = ["--modelo", "m.pt", "--censura", "caja"]

    def test_formato_se_valida_con_la_expresion_de_qr(self):
        self.assertEqual(main.argumentos(self.ARGS + ["--zona", "z-b"]).zona, "Z-B")
        self.assertIsNone(main.argumentos(self.ARGS).zona)
        for malo in ("B", "ZONA:Z-B", "Z-", "Z-b!", ""):
            with self.assertRaises(SystemExit, msg=malo):
                main.argumentos(self.ARGS + ["--zona", malo])

    def test_vale_hasta_que_un_qr_la_cambia(self):
        f = Falso()
        p = proceso(f)
        p.estado.fijar_zona_inicial("Z-B")
        next(correr(p, 1))
        self.assertEqual((p.estado.zona, p.estado.zona_inicial), ("Z-B", True))
        f.qr = [LecturaQR("ZONA:Z-C", (900.0, 600.0, 960.0, 660.0))]
        next(correr(p, 1))
        self.assertEqual((p.estado.zona, p.estado.zona_inicial), ("Z-C", False))

    def test_un_qr_de_la_misma_zona_la_confirma(self):
        f = Falso()
        p = proceso(f)
        p.estado.fijar_zona_inicial("Z-B")
        f.qr = [LecturaQR("ZONA:Z-B", (900.0, 600.0, 960.0, 660.0))]
        next(correr(p, 1))
        self.assertEqual((p.estado.zona, p.estado.zona_inicial), ("Z-B", False))


class TestQrCada(unittest.TestCase):
    def test_lee_qr_solo_cada_n_cuadros(self):
        f = Falso()
        list(correr(proceso(f, qr_cada=2), 5))
        self.assertEqual(f.lectura.llamadas, 3)  # cuadros 0, 2 y 4

    def test_trabajador_se_asocia_en_el_cuadro_de_lectura(self):
        f = Falso()
        f.qr = [LecturaQR("TRAB:W-001", QR_CASCO)]
        p = proceso(f, qr_cada=2)
        _, _, d0 = next(correr(p, 1))
        _, _, d1 = next(correr(p, 1))
        self.assertEqual((d0.liberadas, d1.liberadas), (1, 1))  # sigue vigente (menos de 3 s)

    def test_los_cuadros_sin_lectura_no_renuevan_el_qr(self):
        f = Falso()
        f.qr = [LecturaQR("TRAB:W-001", QR_CASCO)]
        p = proceso(f, qr_cada=2)
        next(correr(p, 1))
        visto = p.estado.qr_visto[7]
        next(correr(p, 1))  # cuadro sin lectura: aunque se dibuje el QR anterior
        self.assertEqual(p.estado.qr_visto[7], visto)

    def test_sin_qr_la_persona_liberada_se_vuelve_a_censurar_igual(self):
        f = Falso()
        f.qr = [LecturaQR("TRAB:W-001", QR_CASCO)]
        p = proceso(f, qr_cada=2)
        next(correr(p, 1))
        f.qr = []  # el QR deja de verse
        p.estado.qr_visto[7] -= censura.VIGENCIA_QR_S + 0.1  # pasaron más de 3 s
        _, _, d = next(correr(p, 1))  # cuadro sin lectura
        self.assertEqual((d.liberadas, d.censuradas), (0, 1))


if __name__ == "__main__":
    unittest.main()
