import hashlib
import re
from dataclasses import dataclass
from pathlib import Path

import pymupdf


@dataclass(frozen=True)
class PageText:
    numero_pagina: int
    texto: str


@dataclass(frozen=True)
class ExtractedDocument:
    nombre: str
    procedencia: str
    documento_hash: str
    paginas: tuple[PageText, ...]
    institution_emisora: str | None
    tipo_documento: str
    tematica: str
    anio: str | None


def limpiar_texto(texto: str) -> str:
    texto = texto.replace("\x00", " ")
    texto = texto.replace("\r\n", "\n").replace("\r", "\n")
    texto = re.sub(r"[ \t]+", " ", texto)
    texto = re.sub(r"\n[ \t]+", "\n", texto)
    texto = re.sub(r"\n{3,}", "\n\n", texto)
    return texto.strip()


def metadata_por_nombre(nombre: str) -> tuple[str | None, str, str, str | None]:
    nombre_bajo = nombre.lower()
    if "ds44" in nombre_bajo:
        return "Emisor no identificado en el nombre del archivo", "decreto", "prevencion de riesgos y registro de accidentes", None
    if "decreto 594" in nombre_bajo:
        return "Ministerio de Salud", "decreto", "ambiente laboral y prevencion de riesgos", "2000"
    if "ley 16744" in nombre_bajo or "ley-chile-16744" in nombre_bajo:
        return "Biblioteca del Congreso Nacional", "ley", "accidentes del trabajo y enfermedades profesionales", "1968"
    if "19628" in nombre_bajo:
        return "Biblioteca del Congreso Nacional", "ley", "privacidad y proteccion de datos personales", "1999"
    if "re-668" in nombre_bajo:
        return "Instituto de Salud Pública", "guia tecnica", "identificacion y evaluacion de riesgos", "2025"
    if "re-666" in nombre_bajo:
        return "Instituto de Salud Pública", "guia tecnica", "gestion de elementos de proteccion personal", "2025"
    if "guia-de-implementacion-lista-de-verificacion-para-trabajos-en-altura" in nombre_bajo:
        return None, "guia tecnica", "trabajo en altura y prevencion de caidas", "2022"
    if "trabajo en alturas mutual" in nombre_bajo:
        return "Mutual de Seguridad", "catalogo", "capacitacion en seguridad y salud ocupacional", "2022"
    if "mehm" in nombre_bajo:
        return "Instituto de Salud Pública", "guia tecnica", "seguridad en maquinas equipos y herramientas motrices", "2023"
    if "vigilancia" in nombre_bajo:
        return "Organismo no identificado en el nombre", "informe", "vigilancia de accidentes y exposicion laboral", None
    return None, "documento", "seguridad y salud ocupacional", None


def extraer_pdf(ruta: Path) -> ExtractedDocument:
    if not ruta.is_file():
        raise FileNotFoundError(str(ruta))
    documento_hash = hashlib.sha256(ruta.read_bytes()).hexdigest()
    paginas: list[PageText] = []
    with pymupdf.open(ruta) as pdf:
        for indice, pagina in enumerate(pdf, start=1):
            texto = limpiar_texto(pagina.get_text("text"))
            if texto:
                paginas.append(PageText(indice, texto))
    institution, tipo, tematica, anio = metadata_por_nombre(ruta.name)
    return ExtractedDocument(
        nombre=ruta.name,
        procedencia=str(ruta.resolve()),
        documento_hash=documento_hash,
        paginas=tuple(paginas),
        institution_emisora=institution,
        tipo_documento=tipo,
        tematica=tematica,
        anio=anio,
    )
