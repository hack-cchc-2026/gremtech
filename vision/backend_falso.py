"""Backend falso para desarrollo (solo librería estándar): NO se usa en la demo.

    python vision/backend_falso.py [--puerto 8080]

Escucha solo en 127.0.0.1 y responde:
  GET  /api/consentimientos/vigentes  -> docs/ejemplos/consentimientos_vigentes.json
  GET  /api/restricciones/vigentes    -> docs/ejemplos/restricciones_vigentes.json
  GET  /api/qr/consultar?codigo=...   -> consulta fail-closed sobre consentimientos + plan.json
  POST /api/qr/consultar-lote         -> consulta por lote {"codigos": [...]}
  POST /api/eventos                   -> valida las claves contra docs/ejemplos/observacion.json,
                                         o contra area.json si trae tipo "area" (contrato v1.4)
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
import re
import sys
import threading
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

EJEMPLOS = Path(__file__).resolve().parents[1] / "docs" / "ejemplos"
MAX_CUERPO = 5_000_000  # una escena pesa unos 250 KB; el margen es amplio
ZONA_CHILE = timezone(timedelta(hours=-3))
ESTADOS = ("abierta", "despejada", "falso_positivo")
CODIGOS_PELIGRO = ("silla", "escalera")
MAQUINARIA_AREA = ("montacargas", "excavadora", "camion", "grua")
CAMPOS_LISTA = ("id", "ts", "zona", "peligros", "estado")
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


def _entero(valor) -> bool:
    return isinstance(valor, int) and not isinstance(valor, bool) and valor >= 0


def validar_area(evento) -> list[str]:
    """Lista de errores; vacía si el evento `area` tiene exactamente las claves de area.json.

    `altura_persona_px` y `detalle_suficiente` pueden ir en null en una zona sin personas.
    """
    ejemplo = _ejemplo("area.json")
    if not isinstance(evento, dict):
        return ["el cuerpo debe ser un objeto JSON"]
    errores: list[str] = []
    _claves(evento, ejemplo, "evento", errores)
    if evento.get("fuente") != "area":
        errores.append(f"fuente: debe ser 'area', no {evento.get('fuente')!r}")
    zonas = evento.get("zonas")
    if not isinstance(zonas, list):
        return errores + ["zonas: debe ser una lista"]
    for i, z in enumerate(zonas):
        donde = f"zonas[{i}]"
        _claves(z, ejemplo["zonas"][0], donde, errores)
        if not isinstance(z, dict):
            continue
        if not isinstance(z.get("zona"), str) or not ZONA_QR_RE.match(f"ZONA:{z.get('zona')}"):
            errores.append(f"{donde}.zona: {z.get('zona')!r} no vale; usa Z-A")
        if "personas" in z and not _entero(z["personas"]):
            errores.append(f"{donde}.personas: entero de 0 o más")
        maq = z.get("maquinaria")
        if "maquinaria" in z and (not isinstance(maq, dict) or any(
                k not in MAQUINARIA_AREA or not _entero(v) for k, v in maq.items())):
            errores.append(f"{donde}.maquinaria: conteo por tipo ({', '.join(MAQUINARIA_AREA)})")
        pel = z.get("peligros")
        if "peligros" in z and (not isinstance(pel, list) or any(p not in PELIGROS_VALIDOS for p in pel)):
            errores.append(f"{donde}.peligros: lista de códigos de la tabla de objetos")
        if "altura_persona_px" in z and z["altura_persona_px"] is not None and not _entero(z["altura_persona_px"]):
            errores.append(f"{donde}.altura_persona_px: entero o null")
        if "detalle_suficiente" in z and z["detalle_suficiente"] not in (True, False, None):
            errores.append(f"{donde}.detalle_suficiente: true, false o null")
    return errores


def resumen_area(evento: dict) -> str:
    """Una línea por evento `area`: cámara y, por zona, personas, máquinas, peligros y detalle."""
    hora = str(evento.get("ts", "?"))[11:19]
    partes = []
    for z in evento.get("zonas", []):
        maq = ", ".join(f"{k} {v}" for k, v in z.get("maquinaria", {}).items())
        detalle = {True: "ok", False: "POCO DETALLE", None: "-"}[z.get("detalle_suficiente")]
        partes.append(f"{z.get('zona')}: {z.get('personas')} pers"
                      + (f", {maq}" if maq else "")
                      + (f", peligros [{', '.join(z.get('peligros', []))}]" if z.get("peligros") else "")
                      + f", altura {z.get('altura_persona_px') if z.get('altura_persona_px') is not None else '-'} px"
                      + f", detalle {detalle}")
    return f"{hora} AREA {evento.get('camara')} | " + " | ".join(partes)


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
    # X-Empresa (contrato v1.4, sección 0): la última vista por "METODO /ruta", para las pruebas.
    empresas: dict[str, str | None] = {}
    ultima_empresa = [None]  # se imprime solo cuando cambia (sin cabecera no dice nada)

    class Manejador(BaseHTTPRequestHandler):
        def parse_request(self):  # cada petición pasa por aquí: se anota su X-Empresa
            ok = super().parse_request()
            if ok:
                self._anotar_empresa()
            return ok

        def _anotar_empresa(self) -> None:
            valor = self.headers.get("X-Empresa")
            clave = f"{self.command} {urlsplit(self.path).path}"
            with candado:
                empresas[clave] = valor
                cambio = valor != ultima_empresa[0]
                ultima_empresa[0] = valor
            if cambio:
                salida(f"[backend_falso] X-Empresa: {valor or '(sin cabecera: empresa por defecto)'} desde {clave}")

        def _con_empresa(self, linea: str) -> str:
            valor = self.headers.get("X-Empresa")
            return f"{linea} empresa={valor}" if valor else linea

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

        def _cuerpo(self):
            """(objeto JSON, tamaño en bytes), o None si ya respondió con el error."""
            cuerpo, error = self._leer_json()
            if error is not None:
                self._responder(*error)
                return None
            return cuerpo, int(self.headers.get("Content-Length") or 0)

        @staticmethod
        def _id_escena(ruta: str):
            prefijo = "/api/escenas/"
            return ruta[len(prefijo):] if ruta.startswith(prefijo) and "/" not in ruta[len(prefijo):] else None

        def do_GET(self):
            url = urlsplit(self.path)
            ruta = url.path
            if ruta == "/api/qr/consultar":
                params = parse_qs(url.query, keep_blank_values=True)
                codigo = params.get("codigo", [None])[0]
                return self._responder(200, consultar_qr(codigo), {"Cache-Control": "no-store"})
            if ruta == "/api/escenas":
                filtros = {k: v[0] for k, v in parse_qs(url.query).items() if k in ("zona", "estado")}
                with candado:
                    lista = [
                        {k: e[k] for k in CAMPOS_LISTA}
                        for e in escenas.values()
                        if all(e[k] == v for k, v in filtros.items())
                    ]
                return self._responder(200, lista)
            if (id_ := self._id_escena(ruta)) is not None:
                with candado:
                    escena = escenas.get(id_)
                if escena is None:
                    return self._responder(404, {"error": f"no existe la escena {id_}"})
                return self._responder(200, escena)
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
            if ruta not in ("/api/eventos", "/api/escenas"):
                return self._responder(404, {"error": "ruta desconocida"})
            leido = self._cuerpo()
            if leido is None:
                return
            cuerpo, tamano = leido
            if ruta == "/api/escenas":
                return self._crear_escena(cuerpo, tamano)
            area = isinstance(cuerpo, dict) and cuerpo.get("tipo") == "area"
            errores = validar_area(cuerpo) if area else validar_evento(cuerpo)
            if errores:
                salida(f"[backend_falso] evento RECHAZADO: {'; '.join(errores)}")
                ejemplo = "area.json" if area else "observacion.json"
                return self._responder(400, {"error": f"el evento no cumple {ejemplo}", "detalle": errores})
            salida(self._con_empresa(resumen_area(cuerpo) if area else resumen(cuerpo)))
            self._responder(200, {"ok": True})

        def _crear_escena(self, escena, tamano: int) -> None:
            errores = validar_escena(escena)
            if errores:
                salida(f"[backend_falso] escena RECHAZADA: {'; '.join(errores)}")
                return self._responder(400, {"error": "la escena no cumple escena.json", "detalle": errores})
            with candado:
                id_ = f"E-{len(escenas) + 1:04d}"
                escenas[id_] = {"id": id_, **escena, "estado": "abierta", "motivo": None}
            salida(self._con_empresa(resumen_escena(id_, escena, tamano)))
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

    servidor = ThreadingHTTPServer(("127.0.0.1", puerto), Manejador)
    servidor.empresas = empresas
    return servidor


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
