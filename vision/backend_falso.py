"""Backend falso para desarrollo (solo librería estándar): NO se usa en la demo.

    python vision/backend_falso.py [--puerto 8080]

Escucha solo en 127.0.0.1 y responde:
  GET  /api/consentimientos/vigentes  -> docs/ejemplos/consentimientos_vigentes.json
  GET  /api/restricciones/vigentes    -> docs/ejemplos/restricciones_vigentes.json
  GET  /api/qr/consultar?codigo=...   -> consulta fail-closed sobre consentimientos + plan.json
  POST /api/qr/consultar-lote         -> consulta por lote {"codigos": [...]}
  POST /api/eventos                   -> valida las claves contra docs/ejemplos/observacion.json
                                         (`ambiente` es opcional); 200, o 400 con el detalle
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

EJEMPLOS = Path(__file__).resolve().parents[1] / "docs" / "ejemplos"
MAX_CUERPO = 1_000_000
ZONA_CHILE = timezone(timedelta(hours=-3))
GET = {
    "/api/consentimientos/vigentes": "consentimientos_vigentes.json",
    "/api/restricciones/vigentes": "restricciones_vigentes.json",
}
TRAB_QR_RE = re.compile(r"^TRAB:(W-\d{3,})$")
TRAB_ID_RE = re.compile(r"^W-\d{3,}$")
ZONA_QR_RE = re.compile(r"^ZONA:(Z-[A-Z0-9]+)$")
PELIGRO_QR_RE = re.compile(r"^(?:PELIGRO:[A-Z_]+|MAQ:[A-Z_]+)$")
PELIGROS_VALIDOS = frozenset({
    "escalera",
    "silla",
    "material_desordenado",
    "PELIGRO:CARGA",
    "PELIGRO:CAIDA",
    "PELIGRO:DESORDEN",
    "PELIGRO:ZANJA",
    "MAQ:EXCAVADORA",
})


def _ejemplo(nombre: str):
    return json.loads((EJEMPLOS / nombre).read_text(encoding="utf-8"))


def _ahora_iso() -> str:
    return datetime.now(ZONA_CHILE).isoformat(timespec="milliseconds")


def consultar_qr(codigo: str | None) -> dict:
    """Consulta un QR usando consentimientos_vigentes.json + plan.json (fail-closed)."""
    ts = _ahora_iso()
    normalizado = (codigo or "").strip().upper()

    m_qr = TRAB_QR_RE.match(normalizado)
    m_id = TRAB_ID_RE.match(normalizado)
    if m_qr or m_id:
        trab_id = m_qr.group(1) if m_qr else normalizado
        codigo_norm = f"TRAB:{trab_id}"
        vigentes = {c.strip().upper() for c in _ejemplo("consentimientos_vigentes.json").get("codigos", [])}
        plan = _ejemplo("plan.json")
        worker = next(
            (t for t in plan.get("trabajadores", []) if str(t.get("id", "")).strip().upper() == trab_id),
            None,
        )
        encontrado = worker is not None
        consent_vigente = encontrado and (codigo_norm in vigentes)
        if consent_vigente:
            estado = "vigente"
        elif encontrado:
            estado = "revocado" if worker.get("consentimiento") else "pendiente"
        else:
            estado = "no_registrado"
        trab_map = None
        if encontrado:
            trab_map = {
                "id": worker.get("id"),
                "alias": worker.get("alias"),
                "rol": worker.get("rol"),
                "cuadrilla": worker.get("cuadrilla"),
                "fecha_consentimiento": worker.get("fecha_consentimiento"),
                "revocado_en": None,
                "motivo_revocacion": None,
            }
        return {
            "ts": ts,
            "codigo_consultado": codigo,
            "codigo_normalizado": codigo_norm,
            "valido": True,
            "tipo": "trabajador",
            "encontrado": encontrado,
            "consentimiento_vigente": consent_vigente,
            "estado_consentimiento": estado,
            "censurar": not consent_vigente,
            "trabajador": trab_map,
        }

    m_zona = ZONA_QR_RE.match(normalizado)
    if m_zona:
        zona_id = m_zona.group(1)
        plan = _ejemplo("plan.json")
        zona = next(
            (z for z in plan.get("zonas", []) if str(z.get("id", "")).strip().upper() == zona_id),
            None,
        )
        encontrada = zona is not None
        zona_map = None
        if encontrada:
            zona_map = {
                "id": zona.get("id"),
                "nombre": zona.get("nombre"),
                "exterior": zona.get("exterior"),
                "capacidad_personas": zona.get("capacidad_personas"),
                "restricciones_activas": [],
            }
        return {
            "ts": ts,
            "codigo_consultado": codigo,
            "codigo_normalizado": normalizado,
            "valido": encontrada,
            "tipo": "zona",
            "encontrado": encontrada,
            "censurar": True,
            "zona": zona_map,
        }

    if PELIGRO_QR_RE.match(normalizado):
        valido = normalizado in PELIGROS_VALIDOS
        peligro_map = {"codigo": normalizado, "conocido_en_contrato": True} if valido else None
        return {
            "ts": ts,
            "codigo_consultado": codigo,
            "codigo_normalizado": normalizado,
            "valido": valido,
            "tipo": "peligro",
            "encontrado": valido,
            "censurar": True,
            "peligro": peligro_map,
        }

    return {
        "ts": ts,
        "codigo_consultado": codigo,
        "codigo_normalizado": normalizado,
        "valido": False,
        "tipo": "desconocido",
        "encontrado": False,
        "censurar": True,
        "mensaje": "Formato de codigo QR no reconocido",
    }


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
        def _responder(self, codigo: int, cuerpo, extra_headers: dict[str, str] | None = None) -> None:
            datos = json.dumps(cuerpo, ensure_ascii=False).encode("utf-8")
            self.send_response(codigo)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            if extra_headers:
                for clave, valor in extra_headers.items():
                    self.send_header(clave, valor)
            self.send_header("Content-Length", str(len(datos)))
            self.end_headers()
            self.wfile.write(datos)

        def _leer_json(self):
            largo = int(self.headers.get("Content-Length") or 0)
            if largo > MAX_CUERPO:
                return None, (413, {"error": "cuerpo demasiado grande"})
            try:
                return json.loads(self.rfile.read(largo).decode("utf-8")), None
            except (ValueError, UnicodeDecodeError) as e:
                return None, (400, {"error": "JSON inválido", "detalle": [str(e)]})

        def do_GET(self):
            partes = urlsplit(self.path)
            ruta = partes.path
            if ruta == "/api/qr/consultar":
                params = parse_qs(partes.query, keep_blank_values=True)
                codigo = params.get("codigo", [None])[0]
                return self._responder(200, consultar_qr(codigo), {"Cache-Control": "no-store"})
            nombre = GET.get(ruta)
            if nombre is None:
                return self._responder(404, {"error": "ruta desconocida"})
            headers = {"Cache-Control": "no-store"} if ruta == "/api/consentimientos/vigentes" else None
            self._responder(200, _ejemplo(nombre), headers)

        def do_POST(self):
            ruta = urlsplit(self.path).path
            if ruta == "/api/qr/consultar-lote":
                cuerpo, error = self._leer_json()
                if error is not None:
                    return self._responder(error[0], error[1])
                if not isinstance(cuerpo, dict) or not isinstance(cuerpo.get("codigos"), list):
                    return self._responder(400, {"error": "El campo 'codigos' debe ser una lista"})
                codigos = cuerpo["codigos"]
                resultados = [consultar_qr(c if isinstance(c, str) or c is None else str(c)) for c in codigos]
                validos = sum(1 for r in resultados if r.get("valido") is True)
                autorizados = sum(1 for r in resultados if r.get("tipo") == "trabajador" and r.get("censurar") is False)
                censurados = sum(1 for r in resultados if r.get("tipo") == "trabajador" and r.get("censurar") is not False)
                return self._responder(
                    200,
                    {
                        "ts": _ahora_iso(),
                        "total": len(resultados),
                        "validos": validos,
                        "trabajadores_autorizados": autorizados,
                        "trabajadores_censurados": censurados,
                        "resultados": resultados,
                    },
                    {"Cache-Control": "no-store"},
                )
            if ruta != "/api/eventos":
                return self._responder(404, {"error": "ruta desconocida"})
            evento, error = self._leer_json()
            if error is not None:
                return self._responder(error[0], error[1])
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
