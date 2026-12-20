"""Ensayo del guion de la demo contra un backend corriendo, sin cámaras.

Recorre los dos agentes como en la demo y dice qué paso falla:
  1. salud del backend y del motor;
  2. vista de altura: evento `area` -> el agente de área pide inspección en la zona;
  3. cámara de casco en la zona -> alertas de EPP;
  4. el portador marca «Cumplida» (solo el estado) -> hallazgo y borrador de recomendación;
  5. el jefe de obra aprueba -> restricciones vigentes;
  6. alguien sin el rol entra a la zona restringida -> alerta ZONA_RESTRINGIDA;
  7. la otra empresa no ve nada de lo anterior.

Uso:  python scripts/ensayo_demo.py [--backend http://localhost:8080] [--zona Z-C]
Contra una versión con clave de acceso, define antes GREMTECH_CLAVE_ACCESO.
Solo usa la biblioteca estándar. Deja datos en la base: correrlo en un stack de ensayo o
reiniciar la base antes de la demo. Entre dos ensayos en la misma zona hay que esperar
2 min (pausa del agente de área) o reiniciar el backend.
"""
from __future__ import annotations

import argparse
import json
import os
import random
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone, timedelta

CHILE = timezone(timedelta(hours=-3))
CODIGOS_EPP = {"EPP_FALTANTE", "SIN_CASCO", "SIN_CHALECO"}


class Fallo(Exception):
    pass


class Api:
    def __init__(self, base: str, empresa: str):
        self.base = base.rstrip("/")
        self.empresa = empresa

    def pedir(self, metodo: str, ruta: str, cuerpo=None, empresa: str | None = None, aceptar=(200, 201)):
        datos = None if cuerpo is None else json.dumps(cuerpo).encode("utf-8")
        req = urllib.request.Request(self.base + ruta, data=datos, method=metodo)
        req.add_header("Content-Type", "application/json")
        req.add_header("X-Empresa", empresa or self.empresa)
        clave = os.environ.get("GREMTECH_CLAVE_ACCESO", "").strip()
        if clave:  # versión publicada con clave de acceso
            req.add_header("X-Gremtech-Clave", clave)
        try:
            with urllib.request.urlopen(req, timeout=90) as r:
                texto = r.read().decode("utf-8")
                return r.status, (json.loads(texto) if texto else None)
        except urllib.error.HTTPError as e:
            texto = e.read().decode("utf-8", "replace")
            if e.code in aceptar:
                return e.code, None
            raise Fallo(f"{metodo} {ruta} respondió {e.code}: {texto[:300]}") from None
        except urllib.error.URLError as e:
            raise Fallo(f"No se pudo conectar a {self.base}{ruta}: {e.reason}") from None


def ahora() -> str:
    return datetime.now(CHILE).isoformat(timespec="milliseconds")


def esperar(descripcion: str, funcion, segundos: float):
    fin = time.monotonic() + segundos
    while True:
        valor = funcion()
        if valor:
            return valor
        if time.monotonic() > fin:
            raise Fallo(f"No llegó en {segundos:.0f} s: {descripcion}")
        time.sleep(1)


def mensajes_nuevos(api: Api, vistos: set) -> list[dict]:
    _, lista = api.pedir("GET", "/api/agentes/conversacion")
    return [m for m in (lista or []) if m.get("id") not in vistos]


def ensayo(args) -> int:
    api = Api(args.backend, args.empresa)
    zona = args.zona
    base_track = random.randint(5000, 90000)
    pasos: list[tuple[str, bool, str]] = []

    def paso(nombre: str, funcion):
        try:
            detalle = funcion()
            pasos.append((nombre, True, detalle or ""))
            print(f"  OK   {nombre}" + (f" · {detalle}" if detalle else ""))
            return True
        except Fallo as e:
            pasos.append((nombre, False, str(e)))
            print(f"  FALLA {nombre} · {e}")
            return False

    estado: dict = {}

    def salud():
        _, empresas = api.pedir("GET", "/api/empresas")
        ids = [e.get("id") for e in (empresas or [])] if isinstance(empresas, list) else empresas
        if args.motor:
            with urllib.request.urlopen(args.motor.rstrip("/") + "/salud", timeout=10) as r:
                motor = json.loads(r.read().decode("utf-8"))
            return f"empresas {ids} · motor {motor.get('estado', motor)}"
        return f"empresas {ids}"

    def altura():
        _, previos = api.pedir("GET", "/api/agentes/conversacion")
        estado["vistos"] = {m.get("id") for m in (previos or [])}
        evento = {
            "tipo": "area", "ts": ahora(), "camara": "cam-area", "fuente": "area", "fps": 9.5,
            "zonas": [
                {"zona": "Z-A", "personas": 3, "maquinaria": {"excavadora": 1}, "peligros": [],
                 "altura_persona_px": 64, "detalle_suficiente": True},
                {"zona": zona, "personas": 4, "maquinaria": {"montacargas": 1},
                 "peligros": ["material_desordenado"], "altura_persona_px": 21, "detalle_suficiente": False},
            ],
        }
        _, resp = api.pedir("POST", "/api/eventos", evento)
        alertas = [a.get("codigo") for a in (resp or {}).get("alertas", [])]

        def pedido():
            for m in mensajes_nuevos(api, estado["vistos"]):
                if m.get("accion") == "pide_inspeccion" and m.get("zona") == zona:
                    return m
            return None

        m = esperar(f"el agente de área pide inspección en {zona} (¿ensayo hace menos de 2 min?)", pedido, 10)
        if m.get("es_ejemplo"):
            raise Fallo("el pedido real sale marcado como ejemplo")
        estado["instruccion"] = (m.get("refs") or {}).get("instruccion_id")
        if not estado["instruccion"]:
            raise Fallo("el pedido no trae instruccion_id")
        return f"alertas de altura {alertas or 'ninguna'} · {estado['instruccion']}: «{m.get('texto', '')[:70]}»"

    def casco():
        obs = {
            "tipo": "observacion", "ts": ahora(), "camara": "cam-01", "fuente": "webcam", "zona": zona, "fps": 8.0,
            "personas": [
                {"track": base_track, "trabajador": None, "rol": "soldador", "consentimiento": False,
                 "casco": True, "color_casco": None, "chaleco": True, "cerca_de": [],
                 "epp": {"casco": True, "chaleco": True, "guantes": False, "lentes": None, "calzado": True}},
                {"track": base_track + 1, "trabajador": None, "rol": None, "consentimiento": False,
                 "casco": False, "color_casco": None, "chaleco": True, "cerca_de": [],
                 "epp": {"casco": False, "chaleco": True, "guantes": None, "lentes": None, "calzado": None}},
            ],
            "peligros": [], "ambiente": None,
        }
        _, resp = api.pedir("POST", "/api/eventos", obs)
        alertas = (resp or {}).get("alertas", [])
        epp = [a for a in alertas if a.get("codigo") in CODIGOS_EPP]
        if not epp:
            raise Fallo(f"sin alerta de EPP; llegaron {[a.get('codigo') for a in alertas]}")
        return ", ".join(f"{a.get('id')} {a.get('codigo')}" for a in alertas)

    def cumplida():
        _, resp = api.pedir("POST", f"/api/instrucciones/{estado['instruccion']}/acuse", {"estado": "cumplida"})
        hallazgos = (resp or {}).get("hallazgos") or []
        if not hallazgos:
            raise Fallo("el acuse quedó sin hallazgos")

        def recomendacion():
            for m in mensajes_nuevos(api, estado["vistos"]):
                rid = (m.get("refs") or {}).get("recomendacion_id")
                if m.get("accion") == "recomienda" and rid:
                    return rid
            return None

        estado["recomendacion"] = esperar("el agente deja un borrador de recomendación", recomendacion, args.espera_claude)
        _, rec = api.pedir("GET", f"/api/recomendaciones/{estado['recomendacion']}")
        esc = rec.get("escenario") or {}
        citas = rec.get("citas") or []
        if rec.get("estado") != "borrador":
            raise Fallo(f"la recomendación quedó en estado {rec.get('estado')}")
        normas = ", ".join(str(c.get("norma") or c.get("fuente") or c)[:30] for c in citas[:3]) or "sin citas"
        estado["modelo"] = rec.get("modelo")
        return (f"hallazgos {hallazgos} → {estado['recomendacion']} ({rec.get('origen')}, modelo {rec.get('modelo')}) · "
                f"baja {esc.get('reduccion_pct')} % con {esc.get('atraso_h', esc.get('atraso_horas'))} h · {normas}")

    def aprobar():
        api.pedir("POST", f"/api/recomendaciones/{estado['recomendacion']}/decision",
                  {"decision": "aprobada", "motivo": "Ensayo de la demo", "usuario": "jefe_obra"})
        _, vig = api.pedir("GET", "/api/restricciones/vigentes")
        restricciones = (vig or {}).get("restricciones", [])
        propias = [r for r in restricciones if r.get("recomendacion_id") == estado["recomendacion"]] or restricciones
        if not propias:
            raise Fallo("aprobada, pero no quedó ninguna restricción vigente")
        estado["restricciones"] = propias
        return "; ".join(f"{r.get('id')} {r.get('zona')} {r.get('desde')}-{r.get('hasta')} solo {r.get('roles_permitidos')}"
                         for r in propias[:4])

    def zona_restringida():
        hora = args.hora

        def cubre(r):
            try:
                desde = int(str(r.get("desde"))[-8:-6] if "T" in str(r.get("desde")) else str(r.get("desde"))[:2])
                hasta = int(str(r.get("hasta"))[-8:-6] if "T" in str(r.get("hasta")) else str(r.get("hasta"))[:2])
                return desde <= hora < hasta
            except (TypeError, ValueError):
                return True

        r = next((x for x in estado["restricciones"] if cubre(x)), None)
        if r is None:
            raise Fallo(f"ninguna restricción cubre las {hora}:00 (usa --hora)")
        permitidos = r.get("roles_permitidos") or []
        rol = next(x for x in ("soldador", "ayudante", "carpintero", "visita") if x not in permitidos)
        obs = {
            "tipo": "observacion", "ts": ahora(), "camara": "cam-01", "fuente": "webcam", "zona": r.get("zona"), "fps": 8.0,
            "personas": [{"track": base_track + 2, "trabajador": None, "rol": rol, "consentimiento": False,
                          "casco": True, "color_casco": "blanco", "chaleco": True, "cerca_de": []}],
            "peligros": [], "ambiente": None,
        }
        _, resp = api.pedir("POST", "/api/eventos", obs)
        alerta = next((a for a in (resp or {}).get("alertas", []) if a.get("codigo") == "ZONA_RESTRINGIDA"), None)
        if not alerta:
            raise Fallo(f"{rol} entró a {r.get('zona')} y no hubo ZONA_RESTRINGIDA "
                        f"(¿hora simulada distinta de {hora}?); llegaron {[a.get('codigo') for a in (resp or {}).get('alertas', [])]}")
        estado["alerta_restringida"] = alerta.get("id")
        return f"{alerta.get('id')}: {alerta.get('mensaje', '')[:90]}"

    def otra_empresa():
        codigo, _ = api.pedir("GET", f"/api/recomendaciones/{estado['recomendacion']}", empresa=args.otra, aceptar=(404,))
        if codigo != 404:
            raise Fallo(f"{args.otra} ve la recomendación {estado['recomendacion']}")
        _, alertas = api.pedir("GET", "/api/alertas", empresa=args.otra)
        ids = {a.get("id") for a in (alertas or [])}
        # Los ids son por empresa (A-0001 en cada una): se compara el contenido, no el id.
        ajenas = [a for a in (alertas or []) if a.get("zona") == zona and "Ensayo" in str(a)]
        if ajenas:
            raise Fallo(f"{args.otra} ve alertas del ensayo: {ajenas[:2]}")
        return f"{args.otra}: recomendación 404, {len(ids)} alertas propias"

    print(f"Ensayo de la demo · {args.backend} · {args.empresa} · zona {zona}")
    for nombre, funcion in [
        ("Salud", salud),
        ("1. Altura: el agente de área pide inspección", altura),
        ("2. Casco: alerta de EPP en la zona", casco),
        ("3. Portador «Cumplida»: hallazgo y borrador", cumplida),
        ("4. Jefe de obra aprueba: restricciones", aprobar),
        ("5. Sin el rol en la zona: ZONA_RESTRINGIDA", zona_restringida),
        ("6. La otra empresa no ve nada", otra_empresa),
    ]:
        if not paso(nombre, funcion) and nombre != "6. La otra empresa no ve nada":
            break

    ok = all(p[1] for p in pasos) and len(pasos) == 7
    print()
    if ok:
        claude = "con Claude" if estado.get("modelo") and estado["modelo"] != "plantilla" else "sin Claude (plantilla)"
        print(f"Ensayo completo: los 7 pasos funcionan ({claude}).")
    else:
        print("Ensayo incompleto: revisa el primer paso que falló.")
    return 0 if ok else 1


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--backend", default="http://localhost:8080")
    p.add_argument("--motor", default="http://localhost:8000", help="vacío para no revisar el motor")
    p.add_argument("--empresa", default="EMP-01")
    p.add_argument("--otra", default="EMP-02")
    p.add_argument("--zona", default="Z-C")
    p.add_argument("--hora", type=int, default=11, help="hora simulada del backend (EVENTOS_HORA_SIMULADA)")
    p.add_argument("--espera-claude", type=float, default=60, help="segundos máximos para el borrador")
    return ensayo(p.parse_args())


if __name__ == "__main__":
    sys.exit(main())
