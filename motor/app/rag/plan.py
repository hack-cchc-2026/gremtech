"""Plan de acción desde la normativa: las medidas que los documentos exigen, sin redactar nada nuevo.

De los fragmentos que encontró el RAG se toman solo las oraciones que imponen una obligación
("deberá", "se prohíbe", "obligatorio"...), tal como están escritas, con su documento y página.
Así cada medida del plan se puede verificar en la fuente; no se usa un modelo de lenguaje.
"""
from __future__ import annotations

import re
import unicodedata

# Marcas de obligación (comparadas sin tildes y en minúsculas).
MARCAS = (
    "debera", "deberan", "debe ", "deben ", "se prohibe", "queda prohibido", "prohibido",
    "obligatori", "estara obligado", "estaran obligados", "sera obligacion", "es obligacion",
    "tendra que", "tendran que", "se exigira",
)
LARGO_MIN = 40
LARGO_MAX = 360
_ORACION = re.compile(r"(?<=[.;:])\s+(?=[A-ZÁÉÍÓÚÑ0-9a-z])")


def _normalizar(texto: str) -> str:
    sin_tildes = unicodedata.normalize("NFD", texto)
    return "".join(c for c in sin_tildes if unicodedata.category(c) != "Mn").lower()


_ENCABEZADO = re.compile(r"^(art[íi]culo|art\.)\s*\d+[°ºo]?\s*(bis)?\s*[.:-]?$", re.IGNORECASE)


def _oraciones(texto: str) -> list[str]:
    """Oraciones del fragmento; un encabezado suelto ("Artículo 53.") se une a la oración que sigue."""
    plano = re.sub(r"\s+", " ", texto or "").strip()
    salida: list[str] = []
    pendiente = ""
    for o in (o.strip() for o in _ORACION.split(plano)):
        if not o:
            continue
        if _ENCABEZADO.match(o):
            pendiente = (pendiente + " " + o).strip()
            continue
        salida.append((pendiente + " " + o).strip() if pendiente else o)
        pendiente = ""
    return salida


def es_medida(oracion: str) -> bool:
    if not (LARGO_MIN <= len(oracion) <= LARGO_MAX + 20):
        return False
    n = _normalizar(oracion) + " "
    return any(m in n for m in MARCAS)


def extraer_medidas(fragmentos: list[dict], maximo: int = 5) -> list[dict]:
    """Medidas en el orden de relevancia de los fragmentos, sin repetir texto."""
    medidas: list[dict] = []
    vistas: set[str] = set()
    for f in fragmentos:
        for oracion in _oraciones(f.get("texto", "")):
            if not es_medida(oracion):
                continue
            clave = _normalizar(oracion)
            if clave in vistas:
                continue
            vistas.add(clave)
            medidas.append({
                "medida": oracion,
                "documento": f.get("documento"),
                "pagina_desde": f.get("pagina_desde"),
                "pagina_hasta": f.get("pagina_hasta"),
                "relevancia": f.get("relevancia"),
            })
            if len(medidas) >= maximo:
                return medidas
    return medidas


def plan_desde_busqueda(busqueda: dict, maximo: int = 5) -> dict:
    medidas = extraer_medidas(busqueda.get("fragmentos") or [], maximo) if busqueda.get("evidencia_suficiente") else []
    return {
        "evidencia_suficiente": bool(medidas),
        "consulta": busqueda.get("consulta"),
        "medidas": medidas,
        "mensaje": (
            "Medidas tomadas textualmente de la normativa encontrada."
            if medidas
            else "La normativa encontrada no trae medidas exigibles para esta consulta."
        ),
    }
