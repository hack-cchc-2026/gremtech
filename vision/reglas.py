"""Reglas que convierten detecciones y QR en el estado de cada persona.

Funciones puras sobre cajas (x1, y1, x2, y2) en píxeles: no dependen del modelo.
"""

from __future__ import annotations

import time
from dataclasses import dataclass, field

# Tabla "Objetos de la demo" de docs/contrato.md
OBJETO_A_CODIGO = {"ladder": "escalera", "chair": "silla"}
MATERIALES = {"wooden planks", "bricks", "box"}
MIN_MATERIALES = 3
MATERIAL_DESORDENADO = "material_desordenado"
CERCA_FACTOR = 1.5


def centro(caja):
    x1, y1, x2, y2 = caja
    return (x1 + x2) / 2, (y1 + y2) / 2


def en_tercio_superior(punto, caja) -> bool:
    x, y = punto
    x1, y1, x2, y2 = caja
    return x1 <= x <= x2 and y1 <= y <= y1 + (y2 - y1) / 3


def dentro(punto, caja) -> bool:
    x, y = punto
    x1, y1, x2, y2 = caja
    return x1 <= x <= x2 and y1 <= y <= y2


def cerca(persona, objeto) -> bool:
    """Distancia horizontal entre centros < 1,5 x altura de la persona."""
    altura = persona[3] - persona[1]
    return abs(centro(persona)[0] - centro(objeto)[0]) < CERCA_FACTOR * altura


def tiene_casco(persona, cascos) -> bool:
    return any(en_tercio_superior(centro(c), persona) for c in cascos)


def tiene_chaleco(persona, chalecos) -> bool:
    return any(dentro(centro(c), persona) for c in chalecos)


def objetos_peligrosos(detecciones) -> list[tuple[str, tuple]]:
    """(codigo, caja) de los objetos que cuentan como peligro en este cuadro."""
    salida = [(OBJETO_A_CODIGO[d.clase], d.caja) for d in detecciones if d.clase in OBJETO_A_CODIGO]
    materiales = [d.caja for d in detecciones if d.clase in MATERIALES]
    if len(materiales) >= MIN_MATERIALES:
        salida += [(MATERIAL_DESORDENADO, c) for c in materiales]
    return salida


def cerca_de(persona, objetos) -> list[str]:
    codigos = {codigo for codigo, caja in objetos if cerca(persona, caja)}
    return sorted(codigos)


def persona_del_qr(punto, personas):
    """Persona cuyo recuadro contiene el QR en su tercio superior (la más chica si hay varias)."""
    candidatas = [p for p in personas if en_tercio_superior(punto, p.caja)]
    if not candidatas:
        return None
    return min(candidatas, key=lambda p: (p.caja[2] - p.caja[0]) * (p.caja[3] - p.caja[1]))


@dataclass
class Estado:
    """Lo que se recuerda entre cuadros: zona actual, trabajador de cada track y peligros por QR."""

    zona: str | None = None
    trabajador_por_track: dict[int, str] = field(default_factory=dict)
    qr_visto: dict[int, float] = field(default_factory=dict)  # track -> última lectura de su TRAB (monotonic)
    peligros_qr: set[str] = field(default_factory=set)
    _bloque: tuple | None = None  # (zona, hora) a la que pertenecen los peligros por QR

    def aplicar_qr(self, lecturas, personas, hora: int, clasificar, t: float | None = None) -> None:
        t = time.monotonic() if t is None else t
        bloque = (self.zona, hora)
        if bloque != self._bloque:
            self.peligros_qr.clear()
            self._bloque = bloque
        for lectura in lecturas:
            tipo_valor = clasificar(lectura.texto)
            if not tipo_valor:
                continue
            tipo, valor = tipo_valor
            if tipo == "zona":
                if valor != self.zona:
                    self.zona = valor
                    self.peligros_qr.clear()  # un PELIGRO:* vale para la zona y hora actual
                    self._bloque = (self.zona, hora)
            elif tipo == "trab":
                p = persona_del_qr(lectura.centro, personas)
                if p is not None and p.track is not None:
                    self.trabajador_por_track[p.track] = valor
                    self.qr_visto[p.track] = t
            elif tipo == "peligro":
                self.peligros_qr.add(valor)


def evaluar_personas(detecciones, estado: Estado, liberados=frozenset()) -> tuple[list[dict], list[dict]]:
    """Devuelve (personas, peligros) con los campos del contrato.

    `liberados`: tracks que la censura deja nítidos; solo ellos llevan consentimiento=true.
    """
    personas = [d for d in detecciones if d.clase == "person" and d.track is not None]
    cascos = [d.caja for d in detecciones if d.clase == "hard hat"]
    chalecos = [d.caja for d in detecciones if d.clase == "safety vest"]
    objetos = objetos_peligrosos(detecciones)

    salida = []
    for p in sorted(personas, key=lambda d: d.track):
        salida.append(
            {
                "track": p.track,
                "trabajador": estado.trabajador_por_track.get(p.track),
                "rol": None,  # vendrá de la ficha del trabajador en el backend
                "consentimiento": p.track in liberados,
                "casco": tiene_casco(p.caja, cascos),
                "color_casco": None,
                "chaleco": tiene_chaleco(p.caja, chalecos),
                "cerca_de": cerca_de(p.caja, objetos),
            }
        )

    peligros = [{"codigo": c, "fuente": "detector"} for c in sorted({c for c, _ in objetos})]
    peligros += [{"codigo": c, "fuente": "qr"} for c in sorted(estado.peligros_qr)]
    return salida, peligros
