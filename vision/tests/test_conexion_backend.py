"""Pruebas de conexión hardened entre visión y backend (sin red externa ni modelos).

    python3 -m unittest vision/tests/test_conexion_backend.py -v
"""

import asyncio
import contextlib
import io
import json
import socket
import sys
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest import mock
from urllib.parse import parse_qs, urlsplit

VISION = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VISION))

import backend_falso  # noqa: E402
import evento  # noqa: E402
import qr  # noqa: E402
import reglas  # noqa: E402
from consentimientos import Consentimientos  # noqa: E402
from qr import LecturaQR  # noqa: E402
from qr_cliente import ClienteQR, EscuchaConsentimientosWS  # noqa: E402

EJEMPLOS = VISION.parent / "docs" / "ejemplos"
OBSERVACION = json.loads((EJEMPLOS / "observacion.json").read_text(encoding="utf-8"))


def _puerto_cerrado() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class _Det:
    def __init__(self, clase, caja, track=None):
        self.clase, self.caja, self.track, self.conf = clase, caja, track, 0.9


class _RelojFalso:
    def __init__(self, inicial: float = 100.0):
        self.t = inicial

    def __call__(self) -> float:
        return self.t

    def avanzar(self, s: float) -> None:
        self.t += s


def _servidor_consentimientos():
    estado = {
        "status": 200,
        "version": 1,
        "etag": '"c-1-abc"',
        "codigos": ["TRAB:W-001", "TRAB:W-002"],
        "trabajadores": [
            {"id": "W-001", "qr_codigo": "TRAB:W-001", "alias": "A", "rol": "constructor"},
            {"id": "W-002", "qr_codigo": "TRAB:W-002", "alias": "B", "rol": "soldador"},
        ],
        "omitir_trabajadores": False,
        "omitir_headers_meta": False,
        "respetar_if_none_match": True,
        "peticiones": [],
    }

    class Manejador(BaseHTTPRequestHandler):
        def do_GET(self):
            partes = urlsplit(self.path)
            params = {k: v[0] for k, v in parse_qs(partes.query, keep_blank_values=True).items()}
            estado["peticiones"].append(
                {
                    "path": partes.path,
                    "params": params,
                    "x_camara": self.headers.get("X-Camara"),
                    "if_none_match": self.headers.get("If-None-Match"),
                }
            )
            if estado["status"] >= 500:
                self.send_response(estado["status"])
                self.end_headers()
                return
            if (
                estado["respetar_if_none_match"]
                and not estado["omitir_headers_meta"]
                and self.headers.get("If-None-Match") == estado["etag"]
            ):
                self.send_response(304)
                self.end_headers()
                return
            cuerpo = {"ts": "2026-12-19T11:42:00.000-03:00", "codigos": estado["codigos"]}
            if not estado["omitir_trabajadores"]:
                cuerpo["version"] = estado["version"]
                cuerpo["trabajadores"] = estado["trabajadores"]
            datos = json.dumps(cuerpo).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            if not estado["omitir_headers_meta"]:
                self.send_header("ETag", estado["etag"])
                self.send_header("X-Consentimiento-Version", str(estado["version"]))
            self.send_header("Content-Length", str(len(datos)))
            self.end_headers()
            self.wfile.write(datos)

        def log_message(self, *args):
            pass

    srv = ThreadingHTTPServer(("127.0.0.1", 0), Manejador)
    hilo = threading.Thread(target=srv.serve_forever, daemon=True)
    hilo.start()
    base = f"http://127.0.0.1:{srv.server_address[1]}"
    return srv, base, estado


class TestConsentimientosConexion(unittest.TestCase):
    def setUp(self):
        self.srv, self.base, self.estado = _servidor_consentimientos()
        self.reloj = _RelojFalso(1000.0)

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()

    def test_headers_query_params_y_roles(self):
        c = Consentimientos(backend_url=self.base, camara="cam-02", reloj=self.reloj)
        c.consultar()

        self.assertEqual(len(self.estado["peticiones"]), 1)
        req = self.estado["peticiones"][0]
        self.assertEqual(req["path"], "/api/consentimientos/vigentes")
        self.assertEqual(req["params"], {"camara": "cam-02", "incluir_detalle": "true"})
        self.assertEqual(req["x_camara"], "cam-02")
        self.assertIsNone(req["if_none_match"])

        self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001", "TRAB:W-002"}))
        self.assertEqual(c.roles(), {"W-001": "constructor", "W-002": "soldador"})
        self.assertEqual(c.rol_de("w-001"), "constructor")
        self.assertEqual(c.rol_de("TRAB:W-002"), "soldador")
        self.assertIsNone(c.rol_de("W-999"))
        self.assertEqual(c.version(), 1)
        self.assertEqual(c.etag(), '"c-1-abc"')

    def test_respuesta_sin_trabajadores_conserva_roles_vacios(self):
        self.estado["omitir_trabajadores"] = True
        self.estado["omitir_headers_meta"] = True
        c = Consentimientos(backend_url=self.base, camara="cam-01", reloj=self.reloj)
        c.consultar()
        self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001", "TRAB:W-002"}))
        self.assertEqual(c.roles(), {})

    def test_if_none_match_y_304_not_modified(self):
        c = Consentimientos(backend_url=self.base, camara="cam-03", ttl_fail_closed_s=10.0, reloj=self.reloj)
        c.consultar()
        self.assertEqual(c.etag(), '"c-1-abc"')

        self.reloj.avanzar(8.0)
        c.consultar()  # debe enviar If-None-Match y recibir 304
        self.assertEqual(self.estado["peticiones"][1]["if_none_match"], '"c-1-abc"')
        self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001", "TRAB:W-002"}))
        self.assertEqual(c.roles(), {"W-001": "constructor", "W-002": "soldador"})

        # El 304 renovó el reloj de éxito: 5 s después (13 s desde el 200) sigue vigente.
        self.reloj.avanzar(5.0)
        self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001", "TRAB:W-002"}))

    def test_ttl_fail_closed_y_recuperacion(self):
        c = Consentimientos(backend_url=self.base, camara="cam-01", ttl_fail_closed_s=120.0, reloj=self.reloj)
        c.consultar()
        self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001", "TRAB:W-002"}))

        self.estado["status"] = 503
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            # Corte breve (< TTL): mantiene lista y roles
            self.reloj.avanzar(60.0)
            c.consultar()
            self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001", "TRAB:W-002"}))
            self.assertEqual(c.roles(), {"W-001": "constructor", "W-002": "soldador"})

            # Corte largo (> TTL): fail-closed
            self.reloj.avanzar(61.0)
            self.assertEqual(c.vigentes(), frozenset())
            self.assertEqual(c.roles(), {})
            self.assertIsNone(c.rol_de("W-001"))

            # Recuperación: vuelve a exponer códigos y roles y limpia _avisado
            self.estado["status"] = 200
            self.estado["version"] = 2
            self.estado["etag"] = '"c-2-def"'
            c.consultar()
            self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001", "TRAB:W-002"}))
            self.assertEqual(c.roles(), {"W-001": "constructor", "W-002": "soldador"})
            self.assertFalse(c._avisado)

    def test_aplicar_evento_ws_ciclo_completo(self):
        c = Consentimientos(backend_url=self.base, ttl_fail_closed_s=30.0, reloj=self.reloj)
        c.consultar()
        self.assertEqual(c.etag(), '"c-1-abc"')

        # Mensajes inválidos se ignoran
        self.assertFalse(c.aplicar_evento_ws({"tipo": "riesgo", "codigos_vigentes": []}))
        self.assertFalse(c.aplicar_evento_ws({"tipo": "consentimiento", "codigos_vigentes": "malo"}))

        # Otorgado v2: agrega W-003 con rol y limpia etag
        self.reloj.avanzar(25.0)
        ok = c.aplicar_evento_ws(
            {
                "tipo": "consentimiento",
                "accion": "otorgado",
                "trabajador": "TRAB:W-003",
                "consentimiento": True,
                "rol": "prevencionista",
                "version": 2,
                "codigos_vigentes": ["TRAB:W-001", "TRAB:W-002", "trab:w-003"],
            }
        )
        self.assertTrue(ok)
        self.assertIsNone(c.etag())
        self.assertEqual(c.version(), 2)
        self.assertIn("TRAB:W-003", c.vigentes())
        self.assertEqual(c.rol_de("W-003"), "prevencionista")

        # Actualizado v3: cambia rol de W-003
        ok = c.aplicar_evento_ws(
            {
                "tipo": "consentimiento",
                "accion": "actualizado",
                "trabajador": "W-003",
                "consentimiento": True,
                "rol": "ingeniero",
                "version": 3,
                "codigos_vigentes": ["TRAB:W-001", "TRAB:W-002", "TRAB:W-003"],
            }
        )
        self.assertTrue(ok)
        self.assertEqual(c.rol_de("W-003"), "ingeniero")

        # Versión vieja v2: se ignora
        self.assertFalse(
            c.aplicar_evento_ws(
                {
                    "tipo": "consentimiento",
                    "accion": "revocado",
                    "trabajador": "W-001",
                    "consentimiento": False,
                    "version": 2,
                    "codigos_vigentes": [],
                }
            )
        )
        self.assertEqual(c.version(), 3)
        self.assertIn("TRAB:W-001", c.vigentes())

        # Revocado v4: elimina W-002 y limpia también cualquier rol huérfano fuera de codigos_vigentes
        ok = c.aplicar_evento_ws(
            {
                "tipo": "consentimiento",
                "accion": "revocado",
                "trabajador": "W-002",
                "consentimiento": False,
                "version": 4,
                "codigos_vigentes": ["TRAB:W-003"],
            }
        )
        self.assertTrue(ok)
        self.assertEqual(c.vigentes(), frozenset({"TRAB:W-003"}))
        self.assertEqual(c.roles(), {"W-003": "ingeniero"})
        self.assertEqual(c.version(), 4)

    def test_ignora_http_200_con_version_mas_vieja_que_ws(self):
        c = Consentimientos(backend_url=self.base, reloj=self.reloj)
        c.consultar()  # version 1
        self.assertTrue(
            c.aplicar_evento_ws(
                {
                    "tipo": "consentimiento",
                    "accion": "revocado",
                    "trabajador": "W-002",
                    "consentimiento": False,
                    "version": 5,
                    "codigos_vigentes": ["TRAB:W-001"],
                }
            )
        )
        # El servidor HTTP responde 200 obsoleto con version 3
        self.estado["version"] = 3
        self.estado["etag"] = '"c-3-old"'
        self.estado["codigos"] = ["TRAB:W-001", "TRAB:W-002"]
        c.consultar()

        self.assertEqual(c.version(), 5)
        self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001"}))
        self.assertEqual(c.roles(), {"W-001": "constructor"})
        self.assertIsNone(c.etag())

    def test_ttl_desactivado_con_cero_o_none(self):
        for ttl in (0.0, None):
            with self.subTest(ttl=ttl):
                c = Consentimientos(backend_url=self.base, ttl_fail_closed_s=ttl, reloj=self.reloj)
                c.consultar()
                self.reloj.avanzar(10_000.0)
                self.assertEqual(c.vigentes(), frozenset({"TRAB:W-001", "TRAB:W-002"}))
                self.assertEqual(c.roles(), {"W-001": "constructor", "W-002": "soldador"})


class TestClienteQR(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.srv = backend_falso.crear_servidor(0, salida=lambda _msg: None)
        cls.base = f"http://127.0.0.1:{cls.srv.server_address[1]}"
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()

    def test_backend_falso_cache_control_no_store(self):
        import requests

        r = requests.get(f"{self.base}/api/consentimientos/vigentes", timeout=3)
        self.assertEqual(r.status_code, 200)
        self.assertEqual(r.headers.get("Cache-Control"), "no-store")

    def test_consultar_online(self):
        cli = ClienteQR(backend_url=self.base, camara="cam-02")

        vig = cli.consultar("TRAB:W-001")
        self.assertTrue(vig["valido"])
        self.assertTrue(vig["encontrado"])
        self.assertTrue(vig["consentimiento_vigente"])
        self.assertFalse(vig["censurar"])
        self.assertEqual(vig["trabajador"]["rol"], "constructor")

        desc = cli.consultar("TRAB:W-999")
        self.assertTrue(desc["valido"])
        self.assertFalse(desc["encontrado"])
        self.assertFalse(desc["consentimiento_vigente"])
        self.assertTrue(desc["censurar"])

        zona = cli.consultar("ZONA:Z-B")
        self.assertTrue(zona["valido"])
        self.assertEqual(zona["tipo"], "zona")
        self.assertTrue(zona["censurar"])

        maq = cli.consultar("MAQ:EXCAVADORA")
        self.assertTrue(maq["valido"])
        self.assertEqual(maq["tipo"], "peligro")
        self.assertTrue(maq["censurar"])

        inv = cli.consultar("INVALIDO")
        self.assertFalse(inv["valido"])
        self.assertTrue(inv["censurar"])

    def test_consultar_lote_online(self):
        cli = ClienteQR(backend_url=self.base, camara="cam-02")
        res = cli.consultar_lote(["TRAB:W-001", "TRAB:W-999", "ZONA:Z-B", "MAQ:EXCAVADORA", "RARO"])
        self.assertEqual(res["total"], 5)
        self.assertEqual(res["validos"], 4)
        self.assertEqual(res["trabajadores_autorizados"], 1)
        self.assertEqual(res["trabajadores_censurados"], 1)
        self.assertEqual(len(res["resultados"]), 5)

    def test_fail_closed_offline(self):
        cerrado = _puerto_cerrado()
        cli = ClienteQR(backend_url=f"http://127.0.0.1:{cerrado}", camara="cam-01", timeout_s=0.3)

        uno = cli.consultar("TRAB:W-001")
        self.assertEqual(
            uno,
            {
                "codigo_consultado": "TRAB:W-001",
                "valido": False,
                "encontrado": False,
                "consentimiento_vigente": False,
                "censurar": True,
                "offline": True,
            },
        )

        lote = cli.consultar_lote(["TRAB:W-001", "ZONA:Z-A"])
        self.assertTrue(lote["offline"])
        self.assertEqual(lote["total"], 2)
        self.assertEqual(lote["validos"], 0)
        self.assertEqual(lote["trabajadores_autorizados"], 0)
        self.assertEqual(lote["trabajadores_censurados"], 0)
        self.assertTrue(all(r["censurar"] is True and r["offline"] is True for r in lote["resultados"]))


class TestEscuchaWS(unittest.TestCase):
    def test_construccion_ws_url(self):
        e_http = EscuchaConsentimientosWS(backend_url="http://localhost:8080/", camara="cam 01")
        self.assertEqual(e_http.ws_url, "ws://localhost:8080/ws/obra?cliente=vision&camara=cam+01")
        e_https = EscuchaConsentimientosWS(backend_url="https://obra.example.cl", camara="cam-02")
        self.assertEqual(e_https.ws_url, "wss://obra.example.cl/ws/obra?cliente=vision&camara=cam-02")

    def test_sin_websockets_no_falla_y_avisa_una_vez(self):
        err = io.StringIO()
        e = EscuchaConsentimientosWS(backend_url="http://127.0.0.1:1", camara="cam-01")
        with contextlib.redirect_stderr(err), mock.patch.dict(sys.modules, {"websockets": None}):
            e._bucle()
            e._bucle()
        self.assertEqual(err.getvalue().count("websockets"), 1)

    def test_push_consentimiento_loopback(self):
        try:
            import websockets
        except ImportError:
            self.skipTest("websockets no instalado")

        recibidos = []
        evento_recibido = threading.Event()
        listo = threading.Event()
        puerto_box = {}
        loop_srv_box = {}

        async def server_main():
            async def handler(ws, *_args):
                await ws.send(json.dumps({"tipo": "riesgo", "valor": 1}))
                await ws.send(
                    json.dumps(
                        {
                            "tipo": "consentimiento",
                            "accion": "revocado",
                            "trabajador": "W-001",
                            "consentimiento": False,
                            "version": 7,
                            "codigos_vigentes": [],
                        }
                    )
                )
                await asyncio.sleep(0.2)

            async with websockets.serve(handler, "127.0.0.1", 0) as server:
                puerto_box["puerto"] = server.sockets[0].getsockname()[1]
                loop_srv_box["stop"] = asyncio.Event()
                loop_srv_box["loop"] = asyncio.get_running_loop()
                listo.set()
                await loop_srv_box["stop"].wait()

        hilo_srv = threading.Thread(target=lambda: asyncio.run(server_main()), daemon=True)
        hilo_srv.start()
        self.assertTrue(listo.wait(timeout=3.0))

        def on_msg(msg):
            recibidos.append(msg)
            evento_recibido.set()

        escucha = EscuchaConsentimientosWS(
            backend_url=f"http://127.0.0.1:{puerto_box['puerto']}",
            camara="cam-09",
            on_consentimiento=on_msg,
            backoff_inicial_s=0.1,
        ).iniciar()
        try:
            self.assertTrue(evento_recibido.wait(timeout=3.0))
            self.assertEqual(len(recibidos), 1)
            self.assertEqual(recibidos[0]["version"], 7)
            self.assertEqual(recibidos[0]["codigos_vigentes"], [])
        finally:
            escucha.detener()
            loop_srv_box["loop"].call_soon_threadsafe(loop_srv_box["stop"].set)
            hilo_srv.join(timeout=3.0)


class TestQrReglasEvento(unittest.TestCase):
    def test_qr_clasificar_maq_y_peligro(self):
        self.assertEqual(qr.clasificar("MAQ:EXCAVADORA"), ("peligro", "MAQ:EXCAVADORA"))
        self.assertEqual(qr.clasificar("  maq:grua_torre "), ("peligro", "MAQ:GRUA_TORRE"))
        self.assertEqual(qr.clasificar("PELIGRO:CARGA"), ("peligro", "PELIGRO:CARGA"))
        self.assertIsNone(qr.clasificar("MAQ:123"))

    def test_reglas_asigna_rol_solo_a_liberados(self):
        dets = [
            _Det("person", (100, 100, 200, 400), track=1),
            _Det("person", (500, 100, 600, 400), track=2),
        ]
        estado = reglas.Estado()
        lecturas = [
            LecturaQR("TRAB:W-001", (140, 120, 160, 140)),
            LecturaQR("TRAB:W-002", (540, 120, 560, 140)),
        ]
        estado.aplicar_qr(lecturas, dets, 11, qr.clasificar, t=0.0)

        personas, _ = reglas.evaluar_personas(
            dets,
            estado,
            liberados=frozenset({1}),
            t=0.5,
            roles={"W-001": "constructor", "W-002": "soldador"},
        )
        por_track = {p["track"]: p for p in personas}
        self.assertEqual(por_track[1]["rol"], "constructor")
        self.assertTrue(por_track[1]["consentimiento"])
        self.assertIsNone(por_track[2]["rol"])
        self.assertFalse(por_track[2]["consentimiento"])

        sin_roles, _ = reglas.evaluar_personas(dets, estado, liberados=frozenset({1}), t=0.5)
        self.assertIsNone(sin_roles[0]["rol"])

    def test_evento_construir_camara_y_orden_de_claves(self):
        ev = evento.construir(
            fuente="webcam",
            zona="Z-B",
            fps=12.34,
            personas=[],
            peligros=[],
            ts="2026-12-19T11:42:05.120-03:00",
            camara="cam-02",
        )
        self.assertEqual(list(ev), [k for k in OBSERVACION if k != "ambiente"])
        self.assertEqual(ev["camara"], "cam-02")
        self.assertEqual(ev["fps"], 12.3)


if __name__ == "__main__":
    unittest.main()
