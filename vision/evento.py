"""Evento `observacion` (docs/ejemplos/observacion.json) y cuándo emitirlo."""

from __future__ import annotations

import json
import os
import sys
import time
from datetime import datetime, timedelta, timezone

ZONA_CHILE = timezone(timedelta(hours=-3))
CAMARA = os.environ.get("VISION_CAMARA", "cam-01")
INTERVALO_S = 1.0
# Anti-rebote: un cambio se emite al tiro, pero no más de 5 eventos por segundo.
MIN_ENTRE_CAMBIOS_S = 0.2


def ahora() -> datetime:
    return datetime.now(ZONA_CHILE)


def marca_tiempo(t: datetime | None = None) -> str:
    return (t or ahora()).astimezone(ZONA_CHILE).isoformat(timespec="milliseconds")


def construir(
    *,
    fuente: str,
    zona: str | None,
    fps: float,
    personas: list,
    peligros: list,
    ts: str | None = None,
    camara: str | None = None,
) -> dict:
    """Mismo orden y claves que observacion.json; `ambiente` es opcional y se omite."""
    return {
        "tipo": "observacion",
        "ts": ts or marca_tiempo(),
        "camara": camara or CAMARA,
        "fuente": fuente,
        "zona": zona,
        "fps": round(fps, 1),
        "personas": personas,
        "peligros": peligros,
    }


def firma(evento: dict) -> str:
    """Lo que cuenta como 'algo cambió': todo menos ts y fps."""
    return json.dumps({k: v for k, v in evento.items() if k not in ("ts", "fps")}, sort_keys=True)


class Emisor:
    """Emite cada 1 s, o antes si cambió el contenido. Escribe JSONL a un archivo o a la salida estándar."""

    def __init__(self, salida: str | None = None):
        self._archivo = open(salida, "a", encoding="utf-8") if salida else None
        self._ultima_firma = None
        self._ultimo_t = 0.0

    def quizas_emitir(self, evento: dict, t: float | None = None) -> bool:
        t = time.monotonic() if t is None else t
        f = firma(evento)
        transcurrido = t - self._ultimo_t
        if transcurrido >= INTERVALO_S or (f != self._ultima_firma and transcurrido >= MIN_ENTRE_CAMBIOS_S):
            self._escribir(evento)
            self._ultima_firma, self._ultimo_t = f, t
            return True
        return False

    def _escribir(self, evento: dict) -> None:
        linea = json.dumps(evento, ensure_ascii=False)
        if self._archivo:
            self._archivo.write(linea + "\n")
            self._archivo.flush()
        else:
            print(linea, file=sys.stdout, flush=True)

    def cerrar(self) -> None:
        if self._archivo:
            self._archivo.close()
