"""EPP por persona: asignación de prendas y campos del evento, sin modelos ni red.

    python -m unittest discover -s vision/tests
"""

import json
import sys
import unittest
from pathlib import Path

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import epp  # noqa: E402
import reglas  # noqa: E402
from detector import Deteccion  # noqa: E402

# Persona de 200 x 400: la cabeza es el tercio superior (y 100 a 233).
PERSONA = Deteccion("person", (100, 100, 300, 500), 0.9, track=1)
CAJA = PERSONA.caja
CABEZA = (170, 110, 230, 160)
TRONCO = (140, 250, 260, 380)
MANO = (110, 380, 150, 420)


def prenda(clase, caja, conf=0.8):
    return Deteccion(clase, caja, conf)


def evento_de(detecciones_epp, personas=(PERSONA,)):
    out, _ = reglas.evaluar_personas(list(personas), reglas.Estado(), t=0.0, detecciones_epp=detecciones_epp)
    return out


class TestAsignacion(unittest.TestCase):
    def test_prenda_vista_es_true_y_su_falta_es_false(self):
        r = epp.epp_por_persona([CAJA], [prenda("helmet", CABEZA), prenda("no_gloves", MANO)])[0]
        self.assertIs(r["casco"], True)
        self.assertIs(r["guantes"], False)

    def test_lo_que_no_se_ve_es_null_no_false(self):
        r = epp.epp_por_persona([CAJA], [prenda("helmet", CABEZA)])[0]
        self.assertEqual([r["chaleco"], r["guantes"], r["lentes"], r["calzado"]], [None] * 4)

    def test_si_se_contradice_va_null_y_no_alerta(self):
        r = epp.epp_por_persona([CAJA], [prenda("helmet", CABEZA), prenda("no_helmet", CABEZA)])[0]
        self.assertIsNone(r["casco"])

    def test_la_falta_pide_mas_confianza_que_la_presencia(self):
        r = epp.epp_por_persona([CAJA], [prenda("no_vest", TRONCO, conf=0.45), prenda("helmet", CABEZA, conf=0.40)])[0]
        self.assertIsNone(r["chaleco"])
        self.assertIs(r["casco"], True)
        r = epp.epp_por_persona([CAJA], [prenda("no_vest", TRONCO, conf=0.55)])[0]
        self.assertIs(r["chaleco"], False)

    def test_un_casco_en_el_tronco_no_cuenta_como_casco(self):
        r = epp.epp_por_persona([CAJA], [prenda("helmet", TRONCO)])[0]
        self.assertIsNone(r["casco"])

    def test_prenda_fuera_de_toda_persona_se_ignora(self):
        r = epp.epp_por_persona([CAJA], [prenda("no_helmet", (700, 110, 760, 160))])[0]
        self.assertIsNone(r["casco"])

    def test_prenda_entre_dos_personas_es_de_la_mas_pequena(self):
        grande = (100, 100, 400, 700)
        chica = (150, 100, 300, 500)
        a, b = epp.asignar([grande, chica], [prenda("no_helmet", (190, 110, 250, 160))])
        self.assertEqual((len(a), len(b)), (0, 1))

    def test_clases_ajenas_al_epp_se_ignoran(self):
        self.assertEqual(epp.epp_por_persona([CAJA], [prenda("forklift", CAJA), prenda("Person", CAJA)])[0],
                         {k: None for k in epp.PRENDAS})


class TestPersonaLejana(unittest.TestCase):
    def test_una_persona_muy_baja_no_lleva_false(self):
        lejana = (500, 300, 530, 340)  # 40 px de alto en un cuadro de 720 (5,5 %)
        dets = [prenda("no_vest", (505, 315, 525, 335), conf=0.9), prenda("helmet", (508, 301, 522, 312))]
        r = epp.epp_por_persona([lejana], dets, alto_cuadro=720)[0]
        self.assertIsNone(r["chaleco"])
        self.assertIs(r["casco"], True)

    def test_una_persona_cercana_si_lleva_false(self):
        r = epp.epp_por_persona([CAJA], [prenda("no_vest", TRONCO)], alto_cuadro=720)[0]  # 400 px: 55 %
        self.assertIs(r["chaleco"], False)

    def test_sin_alto_del_cuadro_no_se_aplica_la_regla(self):
        lejana = (500, 300, 530, 340)
        r = epp.epp_por_persona([lejana], [prenda("no_vest", (505, 315, 525, 335), conf=0.9)])[0]
        self.assertIs(r["chaleco"], False)


class TestEventoConEpp(unittest.TestCase):
    def test_sin_modelo_de_epp_no_hay_clave_epp(self):
        self.assertNotIn("epp", evento_de(None)[0])

    def test_con_modelo_cada_persona_lleva_las_cinco_prendas_del_contrato(self):
        ejemplo = Path(VISION).parents[0] / "docs" / "ejemplos" / "observacion_epp.json"
        claves = set(json.loads(ejemplo.read_text(encoding="utf-8"))["personas"][0]["epp"])
        p = evento_de([])[0]
        self.assertEqual(set(p["epp"]), claves)
        self.assertEqual(set(p["epp"].values()), {None})

    def test_casco_y_chaleco_repiten_epp_cuando_se_ven(self):
        p = evento_de([prenda("no_helmet", CABEZA), prenda("vest", TRONCO)])[0]
        self.assertIs(p["epp"]["casco"], False)
        self.assertIs(p["casco"], False)
        self.assertIs(p["epp"]["chaleco"], True)
        self.assertIs(p["chaleco"], True)

    def test_si_el_modelo_no_ve_la_prenda_queda_la_deteccion_anterior(self):
        casco_mundo = Deteccion("hard hat", CABEZA, 0.9)
        out, _ = reglas.evaluar_personas([PERSONA, casco_mundo], reglas.Estado(), t=0.0, detecciones_epp=[])
        self.assertIsNone(out[0]["epp"]["casco"])
        self.assertIs(out[0]["casco"], True)

    def test_el_modelo_manda_sobre_la_deteccion_anterior(self):
        casco_mundo = Deteccion("hard hat", CABEZA, 0.9)
        out, _ = reglas.evaluar_personas([PERSONA, casco_mundo], reglas.Estado(), t=0.0,
                                         detecciones_epp=[prenda("no_helmet", CABEZA)])
        self.assertIs(out[0]["casco"], False)


if __name__ == "__main__":
    unittest.main()
