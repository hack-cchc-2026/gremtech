"""Backend falso para desarrollo (solo librería estándar): NO se usa en la demo.

    python vision/backend_falso.py [--puerto 8080]

Escucha solo en 127.0.0.1 y responde:
  GET  /api/consentimientos/vigentes  -> docs/ejemplos/consentimientos_vigentes.json
  GET  /api/restricciones/vigentes    -> docs/ejemplos/restricciones_vigentes.json
  POST /api/eventos                   -> valida las claves contra docs/ejemplos/observacion.json
                                         (`ambiente` es opcional); 200, o 400 con el detalle
  POST /api/escenas                   -> contrato v1.3 (1b y 4b): valida contra docs/ejemplos/escena.json
                                         (`es_ejemplo` es opcional, `zona` obligatoria); 201 {"id": "E-0001"}
  GET  /api/escenas[?zona=&estado=]   -> lista sin imágenes
  GET  /api/escenas/{id}              -> la escena completa, o 404
  PATCH /api/escenas/{id}             -> {estado, motivo}; estado: abierta, despejada o falso_positivo
Las escenas viven en memoria mientras corre el servidor.
"""

from __future__ import annotations

import argparse
import json
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

EJEMPLOS = Path(__file__).resolve().parents[1] / "docs" / "ejemplos"
MAX_CUERPO = 5_000_000  # una escena pesa unos 250 KB; el margen es amplio
ESTADOS = ("abierta", "despejada", "falso_positivo")
CODIGOS_PELIGRO = ("silla", "escalera")
CAMPOS_LISTA = ("id", "ts", "zona", "peligros", "estado")
GET = {
    "/api/consentimientos/vigentes": "consentimientos_vigentes.json",
    "/api/restricciones/vigentes": "restricciones_vigentes.json",
}


def _ejemplo(nombre: str):
    return json.loads((EJEMPLOS / nombre).read_text(encoding="utf-8"))


def _claves(obj, esperadas, donde: str, errores: list[str]) -> None:
    if not isinstance(obj, dict):
        errores.append(f"{donde}: debe ser un objeto")
        return
    faltan, sobran = sorted(set(esperadas) - set(obj)), sorted(set(obj) - set(esperadas))
    if faltan:
        errores.append(f"{donde}: faltan {faltan}")
    if sobran:
        errores.append(f"{donde}: sobran {sobran}")


def validar_evento(evento) -> list[str]:
    """Lista de errores; vacía si el evento tiene las mismas claves que observacion.json."""
    ejemplo = _ejemplo("observacion.json")
    errores: list[str] = []
    if not isinstance(evento, dict):
        return ["el cuerpo debe ser un objeto JSON"]
    _claves(evento, [k for k in ejemplo if k != "ambiente"] + (["ambiente"] if "ambiente" in evento else []), "evento", errores)
    for i, p in enumerate(evento.get("personas") or []):
        _claves(p, ejemplo["personas"][0], f"personas[{i}]", errores)
    for i, p in enumerate(evento.get("peligros") or []):
        _claves(p, ejemplo["peligros"][0], f"peligros[{i}]", errores)
    if "ambiente" in evento:
        _claves(evento["ambiente"], ejemplo["ambiente"], "ambiente", errores)
    for campo in ("personas", "peligros"):
        if campo in evento and not isinstance(evento[campo], list):
            errores.append(f"{campo}: debe ser una lista")
    return errores


def validar_escena(escena) -> list[str]:
    """Lista de errores; vacía si la escena tiene las claves de escena.json (`es_ejemplo` es opcional)."""
    ejemplo = _ejemplo("escena.json")
    if not isinstance(escena, dict):
        return ["el cuerpo debe ser un objeto JSON"]
    errores: list[str] = []
    if not isinstance(escena.get("zona"), str) or not escena.get("zona"):
        errores.append("zona: obligatoria (la escena se asigna a una zona)")
    esperadas = [k for k in ejemplo if k not in ("es_ejemplo", "zona")] + (["es_ejemplo"] if "es_ejemplo" in escena else [])
    _claves({k: v for k, v in escena.items() if k != "zona"}, esperadas, "escena", errores)
    peligros = escena.get("peligros")
    if "peligros" in escena and not isinstance(peligros, list):
        errores.append("peligros: debe ser una lista")
    elif isinstance(peligros, list) and not peligros:
        errores.append("peligros: no puede estar vacía (una escena es de un peligro)")
    for i, p in enumerate(peligros if isinstance(peligros, list) else []):
        _claves(p, ejemplo["peligros"][0], f"peligros[{i}]", errores)
        if isinstance(p, dict) and p.get("codigo") not in CODIGOS_PELIGRO:
            errores.append(f"peligros[{i}].codigo: {p.get('codigo')!r} no vale; usa {' o '.join(CODIGOS_PELIGRO)}")
    return errores


def resumen_escena(id_: str, escena: dict, bytes_: int) -> str:
    """Una línea por escena: id, zona, peligros y tamaño en KB. Nunca las imágenes."""
    peligros = [f"{p['codigo']} {p['confianza']}" for p in escena.get("peligros", [])]
    return f"escena {id_} zona={escena.get('zona')} peligros=[{', '.join(peligros)}] {bytes_ / 1024:.1f} KB"


def resumen(evento: dict) -> str:
    """Una línea por evento: hora, zona, personas (track, trabajador, consentimiento) y peligros."""
    hora = str(evento.get("ts", "?"))[11:19]
    personas = [
        f"#{p['track']} {p.get('trabajador') or '-'} {'consent' if p.get('consentimiento') else 'sin-consent'}"
        for p in evento.get("personas", [])
    ]
    peligros = [f"{p['codigo']}({p['fuente']})" for p in evento.get("peligros", [])]
    return (
        f"{hora} zona={evento.get('zona') or '-'} personas={len(personas)} "
        f"[{', '.join(personas)}] peligros=[{', '.join(peligros)}]"
    )


def crear_servidor(puerto: int = 8080, salida=print) -> ThreadingHTTPServer:
    escenas: dict[str, dict] = {}  # id -> escena completa (con estado y motivo)
    candado = threading.Lock()

    class Manejador(BaseHTTPRequestHandler):
        def _responder(self, codigo: int, cuerpo) -> None:
            datos = json.dumps(cuerpo, ensure_ascii=False).encode("utf-8")
            self.send_response(codigo)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(datos)))
            self.end_headers()
            self.wfile.write(datos)

        def _cuerpo(self):
            """(objeto JSON, tamaño en bytes), o None si ya respondió con el error."""
            largo = int(self.headers.get("Content-Length") or 0)
            if largo > MAX_CUERPO:
                self._responder(413, {"error": "cuerpo demasiado grande"})
                return None
            try:
                return json.loads(self.rfile.read(largo).decode("utf-8")), largo
            except (ValueError, UnicodeDecodeError) as e:
                self._responder(400, {"error": "JSON inválido", "detalle": [str(e)]})
                return None

        @staticmethod
        def _id_escena(ruta: str):
            prefijo = "/api/escenas/"
            return ruta[len(prefijo):] if ruta.startswith(prefijo) and "/" not in ruta[len(prefijo):] else None

        def do_GET(self):
            url = urlsplit(self.path)
            if url.path == "/api/escenas":
                filtros = {k: v[0] for k, v in parse_qs(url.query).items() if k in ("zona", "estado")}
                with candado:
                    lista = [
                        {k: e[k] for k in CAMPOS_LISTA}
                        for e in escenas.values()
                        if all(e[k] == v for k, v in filtros.items())
                    ]
                return self._responder(200, lista)
            if (id_ := self._id_escena(url.path)) is not None:
                with candado:
                    escena = escenas.get(id_)
                if escena is None:
                    return self._responder(404, {"error": f"no existe la escena {id_}"})
                return self._responder(200, escena)
            nombre = GET.get(url.path)
            if nombre is None:
                return self._responder(404, {"error": "ruta desconocida"})
            self._responder(200, _ejemplo(nombre))

        def do_POST(self):
            ruta = urlsplit(self.path).path
            if ruta not in ("/api/eventos", "/api/escenas"):
                return self._responder(404, {"error": "ruta desconocida"})
            leido = self._cuerpo()
            if leido is None:
                return
            cuerpo, tamano = leido
            if ruta == "/api/escenas":
                return self._crear_escena(cuerpo, tamano)
            errores = validar_evento(cuerpo)
            if errores:
                salida(f"[backend_falso] evento RECHAZADO: {'; '.join(errores)}")
                return self._responder(400, {"error": "el evento no cumple observacion.json", "detalle": errores})
            salida(resumen(cuerpo))
            self._responder(200, {"ok": True})

        def _crear_escena(self, escena, tamano: int) -> None:
            errores = validar_escena(escena)
            if errores:
                salida(f"[backend_falso] escena RECHAZADA: {'; '.join(errores)}")
                return self._responder(400, {"error": "la escena no cumple escena.json", "detalle": errores})
            with candado:
                id_ = f"E-{len(escenas) + 1:04d}"
                escenas[id_] = {"id": id_, **escena, "estado": "abierta", "motivo": None}
            salida(resumen_escena(id_, escena, tamano))
            self._responder(201, {"id": id_})

        def do_PATCH(self):
            id_ = self._id_escena(urlsplit(self.path).path)
            if id_ is None:
                return self._responder(404, {"error": "ruta desconocida"})
            leido = self._cuerpo()
            if leido is None:
                return
            cambio = leido[0]
            with candado:
                escena = escenas.get(id_)
                if escena is None:
                    return self._responder(404, {"error": f"no existe la escena {id_}"})
                errores = []
                if not isinstance(cambio, dict) or cambio.get("estado") not in ESTADOS:
                    errores.append(f"estado: usa {', '.join(ESTADOS)}")
                if isinstance(cambio, dict) and not isinstance(cambio.get("motivo", ""), str):
                    errores.append("motivo: debe ser texto")
                if errores:
                    return self._responder(400, {"error": "cambio inválido", "detalle": errores})
                escena["estado"], escena["motivo"] = cambio["estado"], cambio.get("motivo")
                # Sin imágenes: la respuesta es la escena actualizada en resumen.
                respuesta = {k: v for k, v in escena.items() if k not in ("fondo_jpg", "profundidad_png")}
            salida(f"escena {id_} -> {cambio['estado']}" + (f" ({cambio['motivo']})" if cambio.get("motivo") else ""))
            self._responder(200, respuesta)

        def log_message(self, *args):  # sin el log por defecto de http.server
            pass

    return ThreadingHTTPServer(("127.0.0.1", puerto), Manejador)


def main(argv=None) -> int:
    p = argparse.ArgumentParser(description="Backend falso de desarrollo (no usar en la demo)")
    p.add_argument("--puerto", type=int, default=8080)
    args = p.parse_args(argv)
    srv = crear_servidor(args.puerto)
    print(f"[backend_falso] escuchando en http://127.0.0.1:{args.puerto} (Ctrl+C para salir)", file=sys.stderr, flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        srv.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
