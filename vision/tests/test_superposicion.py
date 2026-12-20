"""Trazos sobre el video: genéricos, sin identificar a nadie y sin romper el cuadro."""

import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import superposicion as sp  # noqa: E402
from detector import Deteccion  # noqa: E402


def persona(track=7, casco=True, chaleco=True, cerca=(), liberada=False):
    return {"track": track, "trabajador": "T-0042" if liberada else None, "rol": "capataz", "consentimiento": liberada,
            "casco": casco, "chaleco": chaleco, "cerca_de": list(cerca)}


class EtiquetaTest(unittest.TestCase):
    def test_etiquetas_por_epp(self):
        self.assertEqual(sp.etiqueta_persona(persona(casco=False))[0], "Sin casco")
        self.assertEqual(sp.etiqueta_persona(persona(chaleco=False))[0], "Sin chaleco")
        self.assertEqual(sp.etiqueta_persona(persona(casco=False, chaleco=False))[0], "Sin casco ni chaleco")
        self.assertEqual(sp.etiqueta_persona(persona())[0], "EPP completo")
        self.assertEqual(sp.etiqueta_persona(persona(casco=None, chaleco=None))[0], "Persona")
        self.assertEqual(sp.etiqueta_persona(None)[0], "Persona")

    def test_una_persona_liberada_no_se_identifica_en_el_video(self):
        liberada = sp.etiqueta_persona(persona(casco=False, liberada=True))
        censurada = sp.etiqueta_persona(persona(casco=False, liberada=False))
        self.assertEqual(liberada, censurada)
        for prohibido in ("T-0042", "capataz", "7", "#"):
            self.assertNotIn(prohibido, liberada[0])


class TerrenoTest(unittest.TestCase):
    def escena(self):
        frame = np.zeros((540, 960, 3), np.uint8)
        dets = [Deteccion("person", (100, 150, 200, 400), 0.9, 7), Deteccion("ladder", (400, 200, 480, 420), 0.8)]
        return frame, dets, [persona(7, casco=False, cerca=["escalera"])]

    def test_dibuja_persona_peligro_y_linea_guia(self):
        frame, dets, personas = self.escena()
        sp.dibujar_terreno(frame, dets, personas, sp.MemoriaPeligros(), 0.0)
        self.assertGreater(frame[150:400, 100:200].sum(), 0)  # recuadro de la persona
        self.assertGreater(frame[200:420, 400:480].sum(), 0)  # recuadro del peligro
        self.assertGreater(frame[280:300, 250:350].sum(), 0)  # línea guía entre ambos

    def test_sin_detecciones_solo_queda_la_etiqueta_de_estado(self):
        frame = np.zeros((540, 960, 3), np.uint8)
        sp.dibujar_terreno(frame, [], [], sp.MemoriaPeligros(), 0.0)
        self.assertEqual(frame[100:, :].sum(), 0)

    def test_un_peligro_sigue_marcado_unos_segundos_y_luego_se_olvida(self):
        memoria = sp.MemoriaPeligros()
        caja = (400, 200, 480, 420)
        self.assertEqual(len(memoria.actualizar([("escalera", caja)], 0.0)), 1)
        vigente = memoria.actualizar([], 1.5)  # el detector la perdió
        self.assertEqual([(c, round(e, 1)) for c, _, e in vigente], [("escalera", 1.5)])
        self.assertEqual(memoria.actualizar([], 2.6), [])

    def test_el_mismo_objeto_no_se_duplica(self):
        memoria = sp.MemoriaPeligros()
        memoria.actualizar([("escalera", (400, 200, 480, 420))], 0.0)
        self.assertEqual(len(memoria.actualizar([("escalera", (404, 202, 484, 422))], 0.1)), 1)


class AreaTest(unittest.TestCase):
    def test_motivos_siguen_la_regla_del_agente(self):
        self.assertEqual(sp.motivos_zona({"personas": 0})[0], "ok")
        self.assertEqual(sp.motivos_zona({"personas": 2, "detalle_suficiente": False})[:2], ("atencion", ["Sin detalle de EPP"]))
        self.assertEqual(sp.motivos_zona({"personas": 2, "detalle_suficiente": True})[0], "ok")
        nivel, razones, _ = sp.motivos_zona({"personas": 6, "detalle_suficiente": False})
        self.assertEqual((nivel, razones), ("alerta", ["Aglomeración", "Sin detalle de EPP"]))
        self.assertEqual(sp.motivos_zona({"personas": 1, "detalle_suficiente": True, "maquinaria": {"excavadora": 1}})[0], "alerta")

    def test_dibuja_zona_recuadro_y_llamada_sin_salirse_del_cuadro(self):
        pol = {"Z-A": [[0, 100], [300, 100], [300, 400], [0, 400]], "Z-B": [[400, 100], [900, 100], [900, 500], [400, 500]]}
        resumen = [{"zona": "Z-A", "personas": 0}, {"zona": "Z-B", "personas": 6, "detalle_suficiente": False}]
        escena = sp.EscenaArea(pol, (960, 540), [(0, 20, resumen)], 10.0)
        frame = np.zeros((540, 960, 3), np.uint8)
        sp.dibujar_area(frame, 10, escena, [("person", (500, 300, 520, 340)), ("excavator", (600, 200, 700, 260))])
        self.assertGreater(frame[100:500, 400:900].sum(), 0)
        self.assertGreater(frame[300:340, 500:520].sum(), 0)
        self.assertEqual(frame.shape, (540, 960, 3))


if __name__ == "__main__":
    unittest.main()
