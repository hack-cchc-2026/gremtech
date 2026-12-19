"""El evento generado debe tener las mismas claves que docs/ejemplos/observacion.json.

Corre sin modelo ni cámara:
    python -m unittest discover -s vision/tests
"""

import json
import sys
import unittest
from datetime import datetime
from pathlib import Path

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import evento  # noqa: E402
import qr  # noqa: E402
import reglas  # noqa: E402
from qr import LecturaQR  # noqa: E402

EJEMPLO = json.loads((VISION.parent / "docs" / "ejemplos" / "observacion.json").read_text(encoding="utf-8"))
OPCIONALES = {"ambiente"}  # el contrato lo marca opcional; por ahora visión no lo envía


class Det:
    def __init__(self, clase, caja, track=None):
        self.clase, self.caja, self.track, self.conf = clase, caja, track, 0.9


def escena():
    """Persona con casco, chaleco y QR de trabajador, cerca de una escalera; una silla lejos."""
    detecciones = [
        Det("person", (100, 100, 200, 400), track=7),
        Det("hard hat", (130, 100, 170, 130)),
        Det("safety vest", (120, 180, 180, 280)),
        Det("ladder", (300, 50, 380, 400)),
        Det("chair", (1100, 300, 1200, 400)),
    ]
    estado = reglas.Estado()
    lecturas = [LecturaQR("ZONA:Z-B", (600, 0, 650, 50)), LecturaQR("TRAB:W-001", (140, 140, 160, 160)),
                LecturaQR("PELIGRO:CARGA", (700, 0, 750, 50))]
    estado.aplicar_qr(lecturas, [d for d in detecciones if d.clase == "person"], 11, qr.clasificar)
    personas, peligros = reglas.evaluar_personas(detecciones, estado)
    return evento.construir(fuente="webcam", zona=estado.zona, fps=14.83, personas=personas, peligros=peligros)


class TestEvento(unittest.TestCase):
    def setUp(self):
        self.ev = escena()

    def test_claves_del_evento(self):
        self.assertEqual(list(self.ev), [k for k in EJEMPLO if k not in OPCIONALES])

    def test_claves_de_persona(self):
        self.assertTrue(self.ev["personas"])
        for p in self.ev["personas"]:
            self.assertEqual(list(p), list(EJEMPLO["personas"][0]))

    def test_claves_de_peligro(self):
        self.assertTrue(self.ev["peligros"])
        for p in self.ev["peligros"]:
            self.assertEqual(list(p), list(EJEMPLO["peligros"][0]))

    def test_valores(self):
        ev = self.ev
        self.assertEqual((ev["tipo"], ev["camara"], ev["zona"], ev["fps"]), ("observacion", "cam-01", "Z-B", 14.8))
        self.assertTrue(ev["ts"].endswith("-03:00"))
        datetime.fromisoformat(ev["ts"])
        p = ev["personas"][0]
        self.assertEqual(p["trabajador"], "W-001")
        self.assertTrue(p["casco"] and p["chaleco"])
        self.assertEqual(p["cerca_de"], ["escalera"])
        self.assertIsNone(p["rol"])
        self.assertFalse(p["consentimiento"])
        self.assertIn({"codigo": "PELIGRO:CARGA", "fuente": "qr"}, ev["peligros"])
        self.assertIn({"codigo": "silla", "fuente": "detector"}, ev["peligros"])
        json.dumps(ev)  # serializable

    def test_material_desordenado_desde_tres(self):
        persona = Det("person", (100, 100, 200, 400), track=1)
        dos = [persona, Det("box", (250, 350, 300, 400)), Det("bricks", (310, 350, 360, 400))]
        tres = dos + [Det("wooden planks", (370, 380, 470, 400))]
        _, peligros = reglas.evaluar_personas(dos, reglas.Estado())
        self.assertEqual(peligros, [])
        personas, peligros = reglas.evaluar_personas(tres, reglas.Estado())
        self.assertEqual(peligros, [{"codigo": "material_desordenado", "fuente": "detector"}])
        self.assertEqual(personas[0]["cerca_de"], ["material_desordenado"])


if __name__ == "__main__":
    unittest.main()
