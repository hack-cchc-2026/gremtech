"""Pone nombres de personajes a los trabajadores de ejemplo (W-001 a W-005) para la demostración.

Uso: python scripts/personajes_demo.py [--backend http://localhost:8080] [--empresa EMP-01]
Con una versión publicada que pide clave, define antes GREMTECH_CLAVE_ACCESO. Solo cambia el alias:
el id, el rol, el QR y el consentimiento siguen iguales.
"""
import argparse
import json
import os
import urllib.request

NOMBRES = {"W-001": "Pedro Picapiedra", "W-002": "Peter Parker", "W-003": "Luke Skywalker",
           "W-004": "Juan Carlos Bodoque", "W-005": "Walter White"}


def pedir(backend, empresa, ruta, metodo="GET", cuerpo=None):
    req = urllib.request.Request(backend.rstrip("/") + "/api" + ruta, method=metodo,
                                 data=json.dumps(cuerpo).encode() if cuerpo is not None else None)
    req.add_header("X-Empresa", empresa)
    req.add_header("Content-Type", "application/json")
    clave = os.environ.get("GREMTECH_CLAVE_ACCESO", "").strip()
    if clave:
        req.add_header("X-Gremtech-Clave", clave)
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.loads(r.read() or b"null")


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--backend", default="http://localhost:8080")
    ap.add_argument("--empresa", default="EMP-01")
    a = ap.parse_args()
    for w in pedir(a.backend, a.empresa, "/trabajadores"):
        nuevo = NOMBRES.get(w["id"])
        if nuevo and w["alias"] != nuevo:
            pedir(a.backend, a.empresa, "/trabajadores/" + w["id"], "PUT", {"alias": nuevo, "rol": w["rol"], "cuadrilla": w.get("cuadrilla")})
            print(f"{w['id']}: {w['alias']} -> {nuevo}")
        elif nuevo:
            print(f"{w['id']}: ya se llama {nuevo}")


if __name__ == "__main__":
    main()
