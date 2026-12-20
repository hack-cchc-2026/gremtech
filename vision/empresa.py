"""Multiempresa (contrato v1.4, sección 0): `X-Empresa` en toda petición de visión al backend.

La fija main.py desde `--empresa` o `VISION_EMPRESA`, en los dos modos. Sin empresa no se manda la
cabecera y el backend usa su empresa por defecto (transición de v1.3). El WS además la lleva en
la consulta (`/ws/obra?empresa=EMP-01`).
"""

from __future__ import annotations

import os
import re
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit

CABECERA = "X-Empresa"
PATRON = re.compile(r"^EMP-\d{2,}$")  # ids del contrato: EMP-01, EMP-02, ...

_actual: str | None = None


def normalizar(valor: str | None) -> str | None:
    """`emp-01` -> `EMP-01`; None o vacío -> None. ValueError si no tiene la forma EMP-NN."""
    if valor is None or not valor.strip():
        return None
    texto = valor.strip().upper()
    if not PATRON.match(texto):
        raise ValueError(f"empresa {valor!r}: usa el formato EMP-01")
    return texto


def desde_entorno() -> str | None:
    return os.environ.get("VISION_EMPRESA")


def fijar(valor: str | None) -> str | None:
    global _actual
    _actual = normalizar(valor)
    return _actual


def actual() -> str | None:
    return _actual


CABECERA_CLAVE = "X-Gremtech-Clave"


def cabeceras(base: dict | None = None) -> dict:
    """Copia de `base` con `X-Empresa` si hay empresa fijada.

    Contra la versión publicada (con clave de acceso) agrega también `X-Gremtech-Clave` desde
    `GREMTECH_CLAVE_ACCESO`. Se lee en cada llamada: nunca se escribe en eventos ni registros.
    """
    salida = dict(base or {})
    if _actual:
        salida[CABECERA] = _actual
    clave = os.environ.get("GREMTECH_CLAVE_ACCESO", "").strip()
    if clave:
        salida[CABECERA_CLAVE] = clave
    return salida


def en_url(url: str) -> str:
    """Agrega `empresa=` a la consulta (para el WS, que no siempre deja mandar cabeceras)."""
    if not _actual:
        return url
    partes = urlsplit(url)
    consulta = [(k, v) for k, v in parse_qsl(partes.query, keep_blank_values=True) if k != "empresa"]
    consulta.append(("empresa", _actual))
    return urlunsplit(partes._replace(query=urlencode(consulta)))
