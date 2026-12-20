"""Métricas por cuadro: tiempos de cada etapa en ms. No incluyen imágenes ni códigos de trabajador."""

from __future__ import annotations

import csv
import time
from contextlib import contextmanager

import numpy as np

ETAPAS = ["captura", "deteccion", "segmentacion", "qr", "censura", "video", "dibujo", "envio"]
COLUMNAS = ["ts", "fps"] + [f"{e}_ms" for e in ETAPAS] + ["personas", "censuradas", "liberadas"]


@contextmanager
def medir(tiempos: dict, etapa: str):
    """Suma en `tiempos[etapa]` los milisegundos que tarda el bloque."""
    t = time.perf_counter()
    try:
        yield
    finally:
        tiempos[etapa] = tiempos.get(etapa, 0.0) + (time.perf_counter() - t) * 1000


class Metricas:
    def __init__(self, ruta: str | None = None):
        self._archivo = open(ruta, "w", newline="", encoding="utf-8") if ruta else None
        self._csv = csv.writer(self._archivo) if self._archivo else None
        if self._csv:
            self._csv.writerow(COLUMNAS)
        self._valores = {e: [] for e in ETAPAS}  # etapas sin ejecutar cuentan como 0 ms
        self.filas = 0

    def registrar(self, ts: str, fps: float, tiempos: dict, personas: int, censuradas: int, liberadas: int) -> None:
        ms = {e: float(tiempos.get(e, 0.0)) for e in ETAPAS}
        for e in ETAPAS:
            self._valores[e].append(ms[e])
        self.filas += 1
        if self._csv:
            self._csv.writerow([ts, f"{fps:.2f}"] + [f"{ms[e]:.2f}" for e in ETAPAS] + [personas, censuradas, liberadas])
            self._archivo.flush()

    def resumen(self) -> dict[str, tuple[float, float]]:
        """etapa -> (promedio, percentil 95) en ms."""
        return {
            e: (float(np.mean(v)), float(np.percentile(v, 95)))
            for e, v in self._valores.items()
            if v
        }

    def texto(self) -> str:
        filas = [f"  {e:<13}{prom:8.1f} ms {p95:8.1f} ms" for e, (prom, p95) in self.resumen().items()]
        return "etapa        promedio       p95\n" + "\n".join(filas)

    def cerrar(self) -> None:
        if self._archivo:
            self._archivo.close()
