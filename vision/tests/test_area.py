"""Modo área (contrato v1.4, 1c) y X-Empresa (sección 0), sin modelos ni cámara.

    python -m unittest discover -s vision/tests
"""

import asyncio
import json
import os
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest import mock

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import area  # noqa: E402
import backend_falso  # noqa: E402
import empresa  # noqa: E402
import main  # noqa: E402
import video  # noqa: E402
from consentimientos import Consentimientos  # noqa: E402
from detector import Deteccion, clases_que_faltan  # noqa: E402
from enviador import Enviador  # noqa: E402
from escena import Capturador  # noqa: E402
from qr_cliente import ClienteQR, EscuchaConsentimientosWS  # noqa: E402
from test_video import Cliente, esperar  # noqa: E402

VISION = Path(__file__).resolve().parents[1]
AREA_JSON = json.loads((VISION.parent / "docs" / "ejemplos" / "area.json").read_text(encoding="utf-8"))
# Dos zonas lado a lado: Z-A a la izquierda (x 0-400) y Z-B a la derecha (x 400-800), y de 200 a 600.
ZONAS = area.zonas_desde_datos([
    {"zona": "Z-A", "puntos": [[0, 200], [400, 200], [400, 600], [0, 600]]},
    {"zona": "Z-B", "puntos": [[400, 200], [800, 200], [800, 600], [400, 600]]},
])


def persona(x, pie_y, alto=60, ancho=20):
    """Persona con el pie en (x, pie_y)."""
    return Deteccion("person", (x - ancho / 2, pie_y - alto, x + ancho / 2, pie_y), 0.8)


def objeto(clase, x, pie_y, lado=40):
    return Deteccion(clase, (x - lado / 2, pie_y - lado, x + lado / 2, pie_y), 0.7)


class TestConteo(unittest.TestCase):
    def test_conteo_por_poligono_usa_el_pie(self):
        dets = [
            persona(100, 300), persona(200, 500),       # Z-A
            persona(600, 400),                          # Z-B
            persona(300, 700),                          # pie fuera de todo polígono
            # Recuadro mayormente en Z-A (y < 200) pero con el pie en Z-B: cuenta en Z-B.
            Deteccion("person", (380, 0, 460, 250), 0.9),
            persona(100, 150),                          # cuerpo dentro, pie fuera (arriba de Z-A)
        ]
        c = area.contar(dets, ZONAS)
        self.assertEqual(c["Z-A"].personas, 2)
        self.assertEqual(c["Z-B"].personas, 2)
        self.assertEqual(sorted(c["Z-A"].alturas), [60, 60])

    def test_mapeo_de_maquinaria(self):
        self.assertEqual(area.MAQUINARIA, {"forklift": "montacargas", "excavator": "excavadora",
                                           "truck": "camion", "crane": "grua"})
        for clase in ("person", "ladder", "chair", "wooden planks", "bricks", "box", *area.MAQUINARIA):
            self.assertIn(clase, area.CLASES_AREA)
        dets = [objeto("forklift", 100, 300), objeto("forklift", 150, 300), objeto("excavator", 600, 500),
                objeto("truck", 700, 500), objeto("crane", 500, 300), objeto("crane", 500, 100)]  # la última, fuera
        c = area.contar(dets, ZONAS)
        self.assertEqual(dict(c["Z-A"].maquinaria), {"montacargas": 2})
        self.assertEqual(dict(c["Z-B"].maquinaria), {"excavadora": 1, "camion": 1, "grua": 1})
        r = area.resumen_zona("Z-B", [c["Z-B"]])
        self.assertEqual(list(r["maquinaria"]), ["excavadora", "camion", "grua"])  # orden fijo, sin ceros

    def test_peligros_con_los_mismos_codigos_y_la_regla_de_material(self):
        dets = [objeto("ladder", 100, 300), objeto("chair", 600, 300),
                objeto("box", 100, 500), objeto("bricks", 200, 500), objeto("wooden planks", 300, 500),  # 3 en Z-A
                objeto("box", 500, 500), objeto("box", 600, 500)]  # solo 2 en Z-B: no es desorden
        c = area.contar(dets, ZONAS)
        self.assertEqual(c["Z-A"].peligros, {"escalera", "material_desordenado"})
        self.assertEqual(c["Z-B"].peligros, {"silla"})

    def test_detalle_suficiente_con_39_y_41_px(self):
        self.assertEqual(area.ALTURA_MIN_PX, 40)
        for alto, esperado in ((39, False), (40, True), (41, True)):
            c = area.contar([persona(100, 300, alto=alto), persona(200, 400, alto=alto)], ZONAS)["Z-A"]
            r = area.resumen_zona("Z-A", [c])
            self.assertEqual(r["altura_persona_px"], alto)
            self.assertIs(r["detalle_suficiente"], esperado, alto)

    def test_zona_sin_personas(self):
        r = area.resumen_zona("Z-B", [area.contar([], ZONAS)["Z-B"]])
        self.assertEqual(r, {"zona": "Z-B", "personas": 0, "maquinaria": {}, "peligros": [],
                             "altura_persona_px": None, "detalle_suficiente": None})

    def test_mediana_del_intervalo(self):
        acum = area.Acumulador(ZONAS, intervalo_s=2.0)
        cuadros = [[persona(100, 300, 30), persona(150, 300, 30)], [persona(100, 300, 50)],
                   [persona(100, 300, 50), persona(150, 300, 50), objeto("ladder", 300, 300)]]
        for i, dets in enumerate(cuadros):
            acum.agregar(area.contar(dets, ZONAS), t=float(i))
        self.assertFalse(acum.listo(1.9))
        self.assertTrue(acum.listo(2.0))
        z = acum.resumir()[0]
        self.assertEqual(z["personas"], 2)            # mediana baja de 2, 1, 2
        self.assertEqual(z["altura_persona_px"], 50)  # mediana de 30, 30, 50, 50, 50
        self.assertEqual(z["peligros"], [])           # escalera en 1 de 3 cuadros: no alcanza
        self.assertFalse(acum.listo(10.0), "se vació")


class TestEvento(unittest.TestCase):
    def evento(self):
        acum = area.Acumulador(ZONAS)
        acum.agregar(area.contar([persona(100, 300, 64), objeto("excavator", 600, 500)], ZONAS), 0.0)
        return area.construir_evento(acum.resumir(), 9.46, camara="cam-area")

    def test_mismas_claves_que_area_json(self):
        ev = self.evento()
        self.assertEqual(list(ev), list(AREA_JSON))
        for z in ev["zonas"]:
            self.assertEqual(list(z), list(AREA_JSON["zonas"][0]))
        self.assertEqual((ev["tipo"], ev["fuente"], ev["fps"]), ("area", "area", 9.5))
        self.assertEqual(backend_falso.validar_area(ev), [])
        self.assertEqual(backend_falso.validar_area(AREA_JSON), [])

    def test_no_identifica_a_nadie(self):
        texto = json.dumps(self.evento())
        for prohibido in ("track", "trabajador", "W-0", "consentimiento"):
            self.assertNotIn(prohibido, texto)

    def test_backend_falso_rechaza_un_area_mal_formado(self):
        ev = self.evento()
        ev["zonas"][0]["track"] = 7
        ev["zonas"][1]["maquinaria"] = {"bulldozer": 1}
        errores = backend_falso.validar_area(ev)
        self.assertTrue(any("sobran ['track']" in e for e in errores), errores)
        self.assertTrue(any("maquinaria" in e for e in errores), errores)


class TestZonas(unittest.TestCase):
    def test_carga_el_ejemplo(self):
        zonas = area.cargar_zonas(VISION / "zonas_ejemplo.json", 1280, 720)
        self.assertEqual([z.nombre for z in zonas], ["Z-A", "Z-B", "Z-C"])
        self.assertEqual(zonas[0].puntos[0], (40, 300))

    def test_escala_si_el_cuadro_es_otro(self):
        zonas = area.cargar_zonas(VISION / "zonas_ejemplo.json", 640, 360)
        self.assertEqual(zonas[0].puntos[0], (20, 150))

    def test_errores_claros(self):
        malos = [
            ([{"zona": "zona a", "puntos": [[0, 0], [1, 0], [1, 1]]}], "Z-A"),
            ([{"zona": "Z-A", "puntos": [[0, 0], [1, 0]]}], "3 puntos"),
            ([{"zona": "Z-A", "puntos": [[0, 0], [1, 0], ["x", 1]]}], "[x, y]"),
            ([{"zona": "Z-A", "puntos": [[0, 0], [1, 0], [1, 1]]}] * 2, "repetida"),
            ({"zonas": []}, "no vacía"),
        ]
        for datos, texto in malos:
            with self.assertRaises(ValueError) as e:
                area.zonas_desde_datos(datos)
            self.assertIn(texto, str(e.exception))

    def test_guardar_y_cargar(self):
        with tempfile.TemporaryDirectory() as d:
            ruta = Path(d) / "zonas.json"
            area.guardar_zonas(ruta, ZONAS, 800, 600)
            self.assertEqual(area.cargar_zonas(ruta, 800, 600), ZONAS)

    def test_marcador(self):
        m = area.Marcador()
        for x, y in [(0, 0), (10, 0), (10, 10)]:
            m.clic(x, y)
        self.assertFalse(m.tecla(13))  # Enter: Z-A
        m.tecla(13)  # sin puntos: no hace nada
        for x, y in [(20, 0), (30, 0), (30, 10), (99, 99)]:
            m.clic(x, y)
        m.tecla(8)  # Retroceso: quita (99, 99)
        self.assertFalse(m.tecla(ord("c")))  # letra: Z-C
        m.clic(1, 1)
        self.assertTrue(m.tecla(27))  # Esc con 1 punto: termina sin cerrarlo
        self.assertEqual([(z.nombre, len(z.puntos)) for z in m.zonas], [("Z-A", 3), ("Z-C", 3)])


class DetectorFalso:
    def __init__(self, detecciones=None, error=None):
        self.detecciones, self.error = detecciones or [], error

    def detectar(self, cuadro):
        if self.error:
            raise self.error
        return list(self.detecciones)


class TestPrivacidad(unittest.TestCase):
    def setUp(self):
        self.srv = video.ServidorVideo(0, fps_max=1000, espera_s=0.05).iniciar()
        self.cli = Cliente(self.srv.puerto)
        self.assertTrue(esperar(lambda: self.srv.transmision.clientes == 1))

    def tearDown(self):
        self.cli.cerrar()
        self.srv.detener()

    def test_toda_persona_sale_pixelada_con_su_recuadro(self):
        cuadro = np.zeros((600, 800, 3), np.uint8)
        cuadro[::2, ::2] = 255  # textura fina: pixelada queda casi plana
        caja = (100.0, 240.0, 160.0, 400.0)
        det = DetectorFalso([Deteccion("person", caja, 0.3)])
        resultado, error = main.procesar_area(det, ZONAS, cuadro, True, self.srv, "ts-1")
        self.assertIsNone(error)
        _, jpeg = self.cli.parte()
        img = cv2.imdecode(np.frombuffer(jpeg, np.uint8), cv2.IMREAD_GRAYSCALE).astype(float)
        x1, y1, x2, y2 = (int(v) for v in caja)
        self.assertLess(img[y1:y2, x1:x2].std(), 25, "la persona sale pixelada")
        self.assertGreater(img[50:150, 500:700].std(), 60, "el fondo queda nítido")

    def test_si_algo_falla_no_sale_nada(self):
        det = DetectorFalso(error=RuntimeError("detector"))
        resultado, error = main.procesar_area(det, ZONAS, np.zeros((600, 800, 3), np.uint8), True, self.srv, "ts")
        self.assertIsNone(resultado)
        self.assertIsInstance(error, RuntimeError)
        self.assertTrue(self.srv.transmision.suspendida)
        self.assertTrue(self.cli.nada())

    def test_sin_mostrar_ni_video_no_se_toca_el_cuadro(self):
        cuadro = np.full((600, 800, 3), 7, np.uint8)
        cuadro[::2, ::2] = 200
        copia = cuadro.copy()
        area.procesar(DetectorFalso([persona(100, 300)]), ZONAS, cuadro, False)
        self.assertTrue(np.array_equal(cuadro, copia))


class TestOpciones(unittest.TestCase):
    BASE = ["--modelo", "m.pt", "--modo", "area", "--zonas", "z.json"]

    def error(self, argv):
        with mock.patch("sys.stderr"), self.assertRaises(SystemExit):
            main.argumentos(argv)

    def test_modo_area(self):
        args = main.argumentos(self.BASE)  # no pide --modelo-seg
        self.assertEqual((args.modo, args.zonas, args.marcar_zonas), ("area", "z.json", False))
        self.assertEqual(main.argumentos(["--modelo", "m.pt", "--censura", "caja"]).modo, "terreno")
        self.error(["--modelo", "m.pt", "--modo", "area"])  # sin --zonas
        self.error(self.BASE + ["--escenas"])
        self.error(self.BASE + ["--zona", "Z-B"])
        self.error(["--modelo", "m.pt", "--censura", "caja", "--marcar-zonas"])

    def test_empresa(self):
        self.assertEqual(main.argumentos(self.BASE + ["--empresa", "emp-01"]).empresa, "EMP-01")
        self.assertIsNone(main.argumentos(self.BASE).empresa)
        with mock.patch.dict(os.environ, {"VISION_EMPRESA": "EMP-07"}):
            self.assertEqual(main.argumentos(self.BASE).empresa, "EMP-07")
        self.error(self.BASE + ["--empresa", "constructora 1"])

    def test_openvino_sin_las_clases_de_area(self):
        nombres = {i: c for i, c in enumerate(["person", "hard hat", "safety vest", "ladder", "chair"])}
        self.assertEqual(clases_que_faltan(nombres, ["person", "ladder", "forklift", "crane"]), ["forklift", "crane"])


class TestEmpresa(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.lineas = []
        cls.srv = backend_falso.crear_servidor(0, salida=cls.lineas.append)
        cls.hilo = threading.Thread(target=cls.srv.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True)
        cls.hilo.start()
        cls.url = f"http://127.0.0.1:{cls.srv.server_address[1]}"

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()

    def tearDown(self):
        empresa.fijar(None)

    def pedir_todo(self):
        ev = area.construir_evento([area.resumen_zona("Z-A", [area.ConteoZona()])], 5.0)
        Enviador(self.url)._post(Enviador(self.url).url, ev).raise_for_status()
        Consentimientos(self.url, camara="cam-area").consultar()
        ClienteQR(self.url).consultar("TRAB:W-001")
        ClienteQR(self.url).consultar_lote(["TRAB:W-001"])
        escena = json.loads((VISION.parent / "docs" / "ejemplos" / "escena.json").read_text(encoding="utf-8"))
        escena.pop("es_ejemplo", None)
        cap = Capturador(None, backend_url=self.url)
        self.assertEqual(cap._post(cap.url, escena).status_code, 201)

    RUTAS = ["POST /api/eventos", "GET /api/consentimientos/vigentes", "GET /api/qr/consultar",
             "POST /api/qr/consultar-lote", "POST /api/escenas"]

    def test_x_empresa_en_todas_las_peticiones(self):
        empresa.fijar("EMP-02")
        self.pedir_todo()
        for ruta in self.RUTAS:
            self.assertEqual(self.srv.empresas.get(ruta), "EMP-02", ruta)
        self.assertTrue(any("X-Empresa: EMP-02" in l for l in self.lineas), self.lineas)
        self.assertTrue(any(l.endswith("empresa=EMP-02") and "AREA" in l for l in self.lineas), self.lineas)

    def test_sin_empresa_no_va_la_cabecera(self):
        empresa.fijar(None)
        self.pedir_todo()
        for ruta in self.RUTAS:
            self.assertIn(ruta, self.srv.empresas)
            self.assertIsNone(self.srv.empresas[ruta], ruta)

    def test_ws_lleva_cabecera_y_consulta(self):
        empresa.fijar("EMP-03")
        escucha = EscuchaConsentimientosWS(self.url, camara="cam-01")
        self.assertIn("empresa=EMP-03", escucha.ws_url)
        self.assertIn("camara=cam-01", escucha.ws_url)
        visto = {}

        class WsFalso:
            @staticmethod
            def connect(url, **kw):
                visto.update(url=url, **kw)
                escucha._parar.set()
                raise ConnectionError("sin servidor")

        asyncio.run(escucha._correr(WsFalso))
        self.assertEqual(visto["additional_headers"], {"X-Empresa": "EMP-03"})


if __name__ == "__main__":
    unittest.main()
