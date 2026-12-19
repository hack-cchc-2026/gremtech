"""Backend falso para desarrollo (solo librería estándar): NO se usa en la demo.

    python vision/backend_falso.py [--puerto 8080]

Escucha solo en 127.0.0.1 y responde:
  GET  /api/consentimientos/vigentes  -> docs/ejemplos/consentimientos_vigentes.json
  GET  /api/restricciones/vigentes    -> docs/ejemplos/restricciones_vigentes.json
  POST /api/eventos                   -> valida las claves contra docs/ejemplos/observacion.json
                                         (`ambiente` es opcional); 200, o 400 con el detalle
"""

from __future__ import annotations

import argparse
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

EJEMPLOS = Path(__file__).resolve().parents[1] / "docs" / "ejemplos"
MAX_CUERPO = 1_000_000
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
    class Manejador(BaseHTTPRequestHandler):
        def _responder(self, codigo: int, cuerpo) -> None:
            datos = json.dumps(cuerpo, ensure_ascii=False).encode("utf-8")
            self.send_response(codigo)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(datos)))
            self.end_headers()
            self.wfile.write(datos)

        def do_GET(self):
            nombre = GET.get(self.path.split("?")[0])
            if nombre is None:
                return self._responder(404, {"error": "ruta desconocida"})
            self._responder(200, _ejemplo(nombre))

        def do_POST(self):
            if self.path.split("?")[0] != "/api/eventos":
                return self._responder(404, {"error": "ruta desconocida"})
            largo = int(self.headers.get("Content-Length") or 0)
            if largo > MAX_CUERPO:
                return self._responder(413, {"error": "cuerpo demasiado grande"})
            try:
                evento = json.loads(self.rfile.read(largo).decode("utf-8"))
            except (ValueError, UnicodeDecodeError) as e:
                return self._responder(400, {"error": "JSON inválido", "detalle": [str(e)]})
            errores = validar_evento(evento)
            if errores:
                salida(f"[backend_falso] evento RECHAZADO: {'; '.join(errores)}")
                return self._responder(400, {"error": "el evento no cumple observacion.json", "detalle": errores})
            salida(resumen(evento))
            self._responder(200, {"ok": True})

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
