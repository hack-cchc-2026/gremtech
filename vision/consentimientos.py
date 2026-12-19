"""Consentimientos vigentes: GET {BACKEND_URL}/api/consentimientos/vigentes cada 10 s."""

from __future__ import annotations

import json
import os
import sys
import threading
from pathlib import Path
from typing import Callable

import requests

BACKEND_URL = os.environ.get("BACKEND_URL", "http://localhost:8080")
RUTA = "/api/consentimientos/vigentes"
INTERVALO_S = 10.0
TIMEOUT_S = 3.0
EJEMPLO = Path(__file__).resolve().parents[1] / "docs" / "ejemplos" / "consentimientos_vigentes.json"


def _codigos(datos) -> frozenset[str]:
    codigos = datos["codigos"]
    if not isinstance(codigos, list) or not all(isinstance(c, str) for c in codigos):
        raise ValueError("`codigos` debe ser una lista de textos")
    return frozenset(c.strip().upper() for c in codigos)


class Consentimientos:
    """Set de códigos vigentes ("TRAB:W-001"), seguro para hilos.

    Mientras no haya una primera respuesta, el set está vacío y todos se censuran.
    Si el backend no responde:
      - y nunca respondió, la lista queda vacía (todos censurados), salvo con `usar_ejemplo`
        (--consentimientos-ejemplo), que usa `docs/ejemplos/consentimientos_vigentes.json`;
      - y ya había respondido, se mantiene su última lista, para que una caída del
        backend no reviva consentimientos revocados.
    El aviso por stderr sale una sola vez.
    """

    def __init__(
        self,
        backend_url: str | None = None,
        intervalo_s: float = INTERVALO_S,
        respaldo: Path = EJEMPLO,
        obtener: Callable[[], dict] | None = None,
        usar_ejemplo: bool = False,
    ):
        self.url = (backend_url or BACKEND_URL).rstrip("/") + RUTA
        self.intervalo_s = intervalo_s
        self.respaldo = respaldo
        self.usar_ejemplo = usar_ejemplo  # solo con --consentimientos-ejemplo
        self._obtener = obtener or self._get
        self._lock = threading.Lock()
        self._vigentes: frozenset[str] = frozenset()
        self._backend_respondio = False
        self._avisado = False
        self._parar = threading.Event()
        self._hilo: threading.Thread | None = None

    def vigentes(self) -> frozenset[str]:
        with self._lock:
            return self._vigentes

    def contiene(self, codigo: str) -> bool:
        return codigo in self.vigentes()

    def _get(self) -> dict:
        r = requests.get(self.url, timeout=TIMEOUT_S)
        r.raise_for_status()
        return r.json()

    def consultar(self) -> None:
        """Una consulta; la usa el hilo y se puede llamar directo en pruebas."""
        try:
            nuevos = _codigos(self._obtener())
            self._backend_respondio = True
        except Exception as e:
            if not self._avisado:
                self._avisado = True
                if self._backend_respondio:
                    que = "mantengo la última lista recibida"
                elif self.usar_ejemplo:
                    que = f"uso {self.respaldo.name}"
                else:
                    que = "no hay consentimientos vigentes: todos se censuran"
                print(f"[vision] consentimientos: el backend no responde en {self.url} ({type(e).__name__}); {que}", file=sys.stderr, flush=True)
            if self._backend_respondio or not self.usar_ejemplo:
                return
            try:
                nuevos = _codigos(json.loads(self.respaldo.read_text(encoding="utf-8")))
            except Exception as e2:  # sin respaldo legible el set queda como está: todos censurados
                print(f"[vision] consentimientos: no pude leer {self.respaldo} ({e2})", file=sys.stderr, flush=True)
                return
        with self._lock:
            self._vigentes = nuevos

    def _bucle(self) -> None:
        while not self._parar.is_set():
            self.consultar()
            self._parar.wait(self.intervalo_s)

    def iniciar(self) -> "Consentimientos":
        self._hilo = threading.Thread(target=self._bucle, name="consentimientos", daemon=True)
        self._hilo.start()
        return self

    def detener(self) -> None:
        self._parar.set()
        if self._hilo:
            self._hilo.join(timeout=TIMEOUT_S + 1)
