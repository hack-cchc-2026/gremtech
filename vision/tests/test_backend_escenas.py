"""Escenas del backend falso (contrato v1.3, 1b y 4b), sin red externa ni modelos.

    python -m unittest discover -s vision/tests
"""

import copy
import json
import sys
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import backend_falso  # noqa: E402

ESCENA = json.loads((VISION.parent / "docs" / "ejemplos" / "escena.json").read_text(encoding="utf-8"))


def pedir(url, cuerpo=None, metodo=None):
    datos = None if cuerpo is None else json.dumps(cuerpo).encode("utf-8")
    req = urllib.request.Request(url, data=datos, method=metodo, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=5) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read())


def escena(**cambios):
    e = copy.deepcopy(ESCENA)
    for k, v in cambios.items():
        if v is None:
            e.pop(k, None)
        else:
            e[k] = v
    return e


class TestEscenas(unittest.TestCase):
    def setUp(self):
        # Un servidor por prueba: las escenas viven en memoria y los ids empiezan en E-0001.
        self.lineas = []
        self.srv = backend_falso.crear_servidor(0, salida=self.lineas.append)
        self.base = f"http://127.0.0.1:{self.srv.server_address[1]}"
        threading.Thread(target=self.srv.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True).start()
        self.addCleanup(self._cerrar)

    def _cerrar(self):
        self.srv.shutdown()
        self.srv.server_close()

    def crear(self, **cambios):
        return pedir(f"{self.base}/api/escenas", escena(**cambios))

    def test_max_cuerpo_5_mb(self):
        self.assertEqual(backend_falso.MAX_CUERPO, 5_000_000)

    def test_escena_valida_201_con_ids_correlativos(self):
        self.assertEqual(self.crear(), (201, {"id": "E-0001"}))
        sin_es_ejemplo = {k: v for k, v in ESCENA.items() if k != "es_ejemplo"}  # es_ejemplo es opcional
        self.assertEqual(pedir(f"{self.base}/api/escenas", sin_es_ejemplo), (201, {"id": "E-0002"}))
        self.assertEqual(self.lineas[0].split(" KB")[0].split()[-1].replace(".", "").isdigit(), True)

    def test_el_resumen_trae_id_zona_peligros_y_kb_pero_no_la_imagen(self):
        self.crear()
        linea = self.lineas[-1]
        self.assertIn("E-0001", linea)
        self.assertIn("zona=Z-B", linea)
        self.assertIn("silla 0.85", linea)
        self.assertRegex(linea, r"\d+\.\d KB$")
        self.assertNotIn(ESCENA["fondo_jpg"][:40], linea)
        self.assertNotIn(ESCENA["profundidad_png"][:40], linea)

    def test_sin_zona_400_con_detalle(self):
        codigo, cuerpo = self.crear(zona=None)
        self.assertEqual(codigo, 400)
        self.assertIn("zona: obligatoria", " ".join(cuerpo["detalle"]))
        self.assertEqual(pedir(f"{self.base}/api/escenas")[1], [])  # no se guardó

    def test_codigo_de_peligro_invalido_400(self):
        malo = copy.deepcopy(ESCENA["peligros"])
        malo[0]["codigo"] = "carga"
        codigo, cuerpo = self.crear(peligros=malo)
        self.assertEqual(codigo, 400)
        self.assertIn("peligros[0].codigo", " ".join(cuerpo["detalle"]))

    def test_peligros_vacio_400(self):
        codigo, cuerpo = self.crear(peligros=[])
        self.assertEqual(codigo, 400)
        self.assertIn("peligros: no puede estar vacía", " ".join(cuerpo["detalle"]))
        self.assertEqual(pedir(f"{self.base}/api/escenas")[1], [])

    def test_claves_faltantes_o_sobrantes_400(self):
        codigo, cuerpo = self.crear(profundidad_png=None, de_mas=1)
        self.assertEqual(codigo, 400)
        detalle = " ".join(cuerpo["detalle"])
        self.assertIn("faltan ['profundidad_png']", detalle)
        self.assertIn("sobran ['de_mas']", detalle)

    def test_la_lista_no_lleva_imagenes(self):
        self.crear()
        self.crear(zona="Z-C")
        codigo, lista = pedir(f"{self.base}/api/escenas")
        self.assertEqual(codigo, 200)
        self.assertEqual(len(lista), 2)
        for e in lista:
            self.assertEqual(sorted(e), sorted(backend_falso.CAMPOS_LISTA))
            self.assertNotIn("fondo_jpg", e)
            self.assertNotIn("profundidad_png", e)
        self.assertEqual(lista[0]["estado"], "abierta")

    def test_filtros_por_zona_y_estado(self):
        self.crear()
        self.crear(zona="Z-C")
        pedir(f"{self.base}/api/escenas/E-0002", {"estado": "despejada", "motivo": "retirada"}, "PATCH")
        self.assertEqual([e["id"] for e in pedir(f"{self.base}/api/escenas?zona=Z-C")[1]], ["E-0002"])
        self.assertEqual([e["id"] for e in pedir(f"{self.base}/api/escenas?estado=abierta")[1]], ["E-0001"])
        self.assertEqual(pedir(f"{self.base}/api/escenas?zona=Z-C&estado=abierta")[1], [])

    def test_get_por_id_trae_la_escena_completa(self):
        self.crear()
        codigo, e = pedir(f"{self.base}/api/escenas/E-0001")
        self.assertEqual(codigo, 200)
        self.assertEqual(e["fondo_jpg"], ESCENA["fondo_jpg"])
        self.assertEqual((e["id"], e["estado"]), ("E-0001", "abierta"))

    def test_patch_valido_actualiza_estado_y_motivo(self):
        self.crear()
        codigo, e = pedir(f"{self.base}/api/escenas/E-0001", {"estado": "falso_positivo", "motivo": "era una caja"}, "PATCH")
        self.assertEqual(codigo, 200)
        self.assertEqual((e["estado"], e["motivo"]), ("falso_positivo", "era una caja"))
        self.assertNotIn("fondo_jpg", e)
        self.assertEqual(pedir(f"{self.base}/api/escenas/E-0001")[1]["estado"], "falso_positivo")

    def test_patch_con_estado_invalido_400_y_no_cambia(self):
        self.crear()
        for malo in ({"estado": "cerrada"}, {"motivo": "sin estado"}, {"estado": "abierta", "motivo": 5}):
            codigo, cuerpo = pedir(f"{self.base}/api/escenas/E-0001", malo, "PATCH")
            self.assertEqual(codigo, 400, malo)
            self.assertIn("detalle", cuerpo)
        self.assertEqual(pedir(f"{self.base}/api/escenas/E-0001")[1]["estado"], "abierta")

    def test_404_en_escena_inexistente_y_ruta_desconocida(self):
        self.assertEqual(pedir(f"{self.base}/api/escenas/E-0099")[0], 404)
        self.assertEqual(pedir(f"{self.base}/api/escenas/E-0099", {"estado": "abierta"}, "PATCH")[0], 404)
        self.assertEqual(pedir(f"{self.base}/api/escenas/E-0001/impacto")[0], 404)
        self.assertEqual(pedir(f"{self.base}/api/otra", {}, "POST")[0], 404)

    def test_acepta_una_escena_de_varios_mb(self):
        grande = escena(fondo_jpg="A" * 2_000_000)  # pasaba el límite anterior de 1 MB
        self.assertEqual(pedir(f"{self.base}/api/escenas", grande)[0], 201)

    def test_escucha_solo_en_localhost(self):
        self.assertEqual(self.srv.server_address[0], "127.0.0.1")


if __name__ == "__main__":
    unittest.main()
