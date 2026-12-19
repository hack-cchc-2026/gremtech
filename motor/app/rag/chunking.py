import hashlib
from dataclasses import dataclass

from .extraction import ExtractedDocument


@dataclass(frozen=True)
class Chunk:
    id: str
    documento: str
    documento_hash: str
    texto: str
    pagina_desde: int
    pagina_hasta: int
    institution_emisora: str | None
    tipo_documento: str
    tematica: str
    anio: str | None


def partir_texto(texto: str, tamano: int, solapamiento: int) -> list[str]:
    if tamano <= 0:
        raise ValueError("tamano debe ser mayor que cero")
    if solapamiento < 0 or solapamiento >= tamano:
        raise ValueError("solapamiento debe estar entre cero y tamano - 1")
    if len(texto) <= tamano:
        return [texto] if texto else []

    fragmentos: list[str] = []
    inicio = 0
    while inicio < len(texto):
        fin = min(inicio + tamano, len(texto))
        corte = fin
        if fin < len(texto):
            candidatos = (".\n", "\n\n", "\n", ". ", "; ")
            mejor = -1
            for separador in candidatos:
                posicion = texto.rfind(separador, inicio + tamano // 2, fin)
                if posicion > mejor:
                    mejor = posicion + len(separador)
            if mejor > inicio:
                corte = mejor
        parte = texto[inicio:corte].strip()
        if parte:
            fragmentos.append(parte)
        if corte >= len(texto):
            break
        inicio = max(corte - solapamiento, inicio + 1)
    return fragmentos


def generar_chunks(
    documento: ExtractedDocument,
    tamano: int = 1200,
    solapamiento: int = 180,
) -> list[Chunk]:
    chunks: list[Chunk] = []
    for pagina in documento.paginas:
        for parte in partir_texto(pagina.texto, tamano, solapamiento):
            semilla = f"{documento.documento_hash}|{pagina.numero_pagina}|{parte}"
            chunk_id = hashlib.sha256(semilla.encode("utf-8")).hexdigest()
            chunks.append(Chunk(
                id=chunk_id,
                documento=documento.nombre,
                documento_hash=documento.documento_hash,
                texto=parte,
                pagina_desde=pagina.numero_pagina,
                pagina_hasta=pagina.numero_pagina,
                institution_emisora=documento.institution_emisora,
                tipo_documento=documento.tipo_documento,
                tematica=documento.tematica,
                anio=documento.anio,
            ))
    return chunks
