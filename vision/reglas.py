"""Reglas que convierten detecciones y QR en el estado de cada persona.

Funciones puras sobre cajas (x1, y1, x2, y2) en píxeles: no dependen del modelo.
"""

from __future__ import annotations

import time
from collections.abc import Mapping
from dataclasses import dataclass, field

# Tabla "Objetos de la demo" de docs/contrato.md
OBJETO_A_CODIGO = {"ladder": "escalera", "chair": "silla"}
MATERIALES = {"wooden planks", "bricks", "box"}
MIN_MATERIALES = 3
MATERIAL_DESORDENADO = "material_desordenado"
CERCA_FACTOR = 1.5
VIGENCIA_TRABAJADOR_S = 10.0  # el evento lleva `trabajador` solo si su QR se leyó hace menos de esto
OLVIDO_TRACK_S = 10.0  # se olvida la asociación de un track que no se ve hace más de esto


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
    zona_inicial: bool = False  # la zona viene de --zona y ningún QR ZONA:* la ha confirmado o cambiado
    trabajador_por_track: dict[int, str] = field(default_factory=dict)
    qr_visto: dict[int, float] = field(default_factory=dict)  # track -> última lectura de su TRAB (monotonic)
    track_visto: dict[int, float] = field(default_factory=dict)  # track -> última vez que se vio la persona
    peligros_qr: set[str] = field(default_factory=set)
    _bloque: tuple | None = None  # (zona, hora) a la que pertenecen los peligros por QR

    def fijar_zona_inicial(self, zona: str) -> None:
        """Zona de partida (--zona): vale hasta que se lea un QR ZONA:*, que después manda."""
        self.zona, self.zona_inicial = zona, True

    def ver_tracks(self, tracks, t: float | None = None) -> None:
        """Registra los tracks presentes y olvida las asociaciones de los que no se ven hace más de 10 s."""
        t = time.monotonic() if t is None else t
        for tr in tracks:
            if tr is not None:
                self.track_visto[tr] = t
        for tr in [k for k, visto in self.track_visto.items() if t - visto > OLVIDO_TRACK_S]:
            del self.track_visto[tr]
            self.trabajador_por_track.pop(tr, None)
            self.qr_visto.pop(tr, None)

    def trabajador(self, track, t: float | None = None) -> str | None:
        """Código del trabajador de un track, solo si su QR se leyó en los últimos 10 s."""
        t = time.monotonic() if t is None else t
        if track in self.trabajador_por_track and t - self.qr_visto.get(track, float("-inf")) <= VIGENCIA_TRABAJADOR_S:
            return self.trabajador_por_track[track]
        return None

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
                self.zona_inicial = False
                if valor != self.zona:
                    self.zona = valor
                    self.peligros_qr.clear()  # un PELIGRO:* vale para la zona y hora actual
                    self._bloque = (self.zona, hora)
            elif tipo == "trab":
                p = persona_del_qr(lectura.centro, personas)
                if p is not None and p.track is not None:
                    # Un código pertenece a un solo track a la vez.
                    for otro in [k for k, v in self.trabajador_por_track.items() if v == valor and k != p.track]:
                        self.trabajador_por_track.pop(otro)
                        self.qr_visto.pop(otro, None)
                    self.trabajador_por_track[p.track] = valor
                    self.qr_visto[p.track] = t
            elif tipo == "peligro":
                self.peligros_qr.add(valor)


def evaluar_personas(
    detecciones,
    estado: Estado,
    liberados=frozenset(),
    t: float | None = None,
    roles: Mapping[str, str] | None = None,
    detecciones_epp=None,
    alto_cuadro: float | None = None,
) -> tuple[list[dict], list[dict]]:
    """Devuelve (personas, peligros) con los campos del contrato.

    `liberados`: tracks que la censura deja nítidos; solo ellos llevan consentimiento=true.
    `roles`: mapa opcional {trabajador_id: rol}; solo se asigna a tracks en `liberados`.
    `detecciones_epp`: prendas del modelo de EPP (`epp.py`). Con ellas cada persona lleva `epp` y
    `casco`/`chaleco` repiten `epp.casco`/`epp.chaleco` (contrato v1.4); si una prenda no se ve
    queda la detección de YOLO-World. Con `None` no se manda `epp` (como en v1.3).
    `alto_cuadro`: alto del cuadro en píxeles; una persona muy lejana no lleva `false` (ver `epp.py`).
    """
    personas = [d for d in detecciones if d.clase == "person" and d.track is not None]
    cascos = [d.caja for d in detecciones if d.clase == "hard hat"]
    chalecos = [d.caja for d in detecciones if d.clase == "safety vest"]
    objetos = objetos_peligrosos(detecciones)

    personas = sorted(personas, key=lambda d: d.track)
    epps = None
    if detecciones_epp is not None:
        import epp as modulo_epp

        epps = modulo_epp.epp_por_persona([p.caja for p in personas], detecciones_epp, alto_cuadro)

    salida = []
    for i, p in enumerate(personas):
        trab_id = estado.trabajador(p.track, t)
        liberado = p.track in liberados
        rol = None
        if roles and liberado and trab_id:
            rol = roles.get(trab_id)
            if rol is None:
                rol = roles.get(trab_id.strip().upper())
        casco = tiene_casco(p.caja, cascos)
        chaleco = tiene_chaleco(p.caja, chalecos)
        if epps is not None:
            if epps[i]["casco"] is not None:
                casco = epps[i]["casco"]
            if epps[i]["chaleco"] is not None:
                chaleco = epps[i]["chaleco"]
        persona = (
            {
                "track": p.track,
                "trabajador": trab_id,
                "rol": rol,
                "consentimiento": liberado,
                "casco": casco,
                "color_casco": None,
                "chaleco": chaleco,
                "cerca_de": cerca_de(p.caja, objetos),
            }
        )
        if epps is not None:
            persona["epp"] = epps[i]
        salida.append(persona)

    peligros = [{"codigo": c, "fuente": "detector"} for c in sorted({c for c, _ in objetos})]
    peligros += [{"codigo": c, "fuente": "qr"} for c in sorted(estado.peligros_qr)]
    return salida, peligros
