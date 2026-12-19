"""Backend falso y métricas, sin modelos ni cámara.

    python -m unittest discover -s vision/tests
"""

import csv
import json
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import backend_falso  # noqa: E402
import metricas  # noqa: E402

EJEMPLOS = VISION.parent / "docs" / "ejemplos"
OBSERVACION = json.loads((EJEMPLOS / "observacion.json").read_text(encoding="utf-8"))


def pedir(url, cuerpo=None):
    datos = None if cuerpo is None else json.dumps(cuerpo).encode("utf-8")
    req = urllib.request.Request(url, data=datos, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=5) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read())


class TestBackendFalso(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.lineas = []
        cls.srv = backend_falso.crear_servidor(0, salida=cls.lineas.append)
        cls.base = f"http://127.0.0.1:{cls.srv.server_address[1]}"
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()

    def test_escucha_solo_en_localhost(self):
        self.assertEqual(self.srv.server_address[0], "127.0.0.1")

    def test_get_consentimientos_y_restricciones(self):
        for ruta, archivo in [("consentimientos", "consentimientos_vigentes"), ("restricciones", "restricciones_vigentes")]:
            codigo, cuerpo = pedir(f"{self.base}/api/{ruta}/vigentes")
            self.assertEqual(codigo, 200)
            self.assertEqual(cuerpo, json.loads((EJEMPLOS / f"{archivo}.json").read_text(encoding="utf-8")))

    def test_evento_valido_200_con_y_sin_ambiente(self):
        sin_ambiente = {k: v for k, v in OBSERVACION.items() if k != "ambiente"}
        for ev in (OBSERVACION, sin_ambiente):
            codigo, cuerpo = pedir(f"{self.base}/api/eventos", ev)
            self.assertEqual((codigo, cuerpo), (200, {"ok": True}))
        self.assertIn("zona=Z-B", self.lineas[-1])
        self.assertIn("W-001", self.lineas[-1])
        self.assertIn("escalera(detector)", self.lineas[-1])

    def test_evento_sin_claves_400_con_detalle(self):
        malo = {k: v for k, v in OBSERVACION.items() if k not in ("zona", "fps")}
        malo["personas"] = [{"track": 1}]
        codigo, cuerpo = pedir(f"{self.base}/api/eventos", malo)
        self.assertEqual(codigo, 400)
        detalle = " ".join(cuerpo["detalle"])
        self.assertIn("faltan ['fps', 'zona']", detalle)
        self.assertIn("personas[0]", detalle)

    def test_json_invalido_y_ruta_desconocida(self):
        req = urllib.request.Request(f"{self.base}/api/eventos", data=b"{no es json", method="POST")
        with self.assertRaises(urllib.error.HTTPError) as cm:
            urllib.request.urlopen(req, timeout=5)
        self.assertEqual(cm.exception.code, 400)
        self.assertEqual(pedir(f"{self.base}/api/otra")[0], 404)


class TestMetricas(unittest.TestCase):
    def test_resumen_promedio_y_p95(self):
        m = metricas.Metricas()
        for i in range(1, 101):
            m.registrar("2026-12-19T11:00:00.000-03:00", 10.0, {"deteccion": float(i), "qr": 5.0}, 2, 1, 1)
        r = m.resumen()
        self.assertAlmostEqual(r["deteccion"][0], 50.5)
        self.assertAlmostEqual(r["deteccion"][1], 95.05)
        self.assertEqual(r["qr"], (5.0, 5.0))
        self.assertEqual(r["segmentacion"], (0.0, 0.0))  # etapa que no corrió: 0 ms
        self.assertIn("deteccion", m.texto())

    def test_csv_con_columnas_y_sin_codigos_de_trabajador(self):
        with tempfile.TemporaryDirectory() as d:
            ruta = Path(d) / "m.csv"
            m = metricas.Metricas(str(ruta))
            tiempos = {}
            with metricas.medir(tiempos, "censura"):
                pass
            m.registrar("2026-12-19T11:00:00.000-03:00", 9.5, tiempos, 3, 2, 1)
            m.cerrar()
            with ruta.open(encoding="utf-8") as f:
                filas = list(csv.reader(f))
        self.assertEqual(filas[0], metricas.COLUMNAS)
        self.assertEqual(len(filas), 2)
        self.assertEqual(filas[1][-3:], ["3", "2", "1"])
        self.assertFalse(any("W-" in c or "TRAB" in c for f in filas for c in f))
        for e in ("captura", "deteccion", "segmentacion", "qr", "censura", "dibujo", "envio"):
            self.assertIn(f"{e}_ms", filas[0])


if __name__ == "__main__":
    unittest.main()
