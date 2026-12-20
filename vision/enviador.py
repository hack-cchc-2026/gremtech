"""Envío de eventos al backend: POST {BACKEND_URL}/api/eventos desde un hilo.

Cada evento es una foto del momento: si el backend no responde se descartan los
viejos y solo se reintenta con el más reciente.
"""

from __future__ import annotations

import os
import sys
import threading

import requests

import empresa

BACKEND_URL = os.environ.get("BACKEND_URL", "http://localhost:8080")
RUTA = "/api/eventos"
TIMEOUT_S = 2.0
REINTENTO_S = 1.0


class Enviador:
    def __init__(self, backend_url: str | None = None, post=None, reintento_s: float = REINTENTO_S):
        self.url = (backend_url or BACKEND_URL).rstrip("/") + RUTA
        # Una sesión reutiliza la conexión: contra el backend publicado (HTTPS) no se negocia TLS por evento.
        self._sesion = None if post else requests.Session()
        self._post = post or (lambda url, evento: self._sesion.post(url, json=evento, headers=empresa.cabeceras(), timeout=TIMEOUT_S))
        self.reintento_s = reintento_s
        self._pendiente = None  # solo el más reciente
        self._cond = threading.Condition()
        self._parar = False
        self._hilo: threading.Thread | None = None
        self.conectado = False
        self.descartados = 0
        self._aviso_4xx = False

    def enviar(self, evento: dict) -> None:
        """Deja el evento como el único pendiente; si había otro sin enviar, se descarta."""
        with self._cond:
            if self._pendiente is not None:
                self.descartados += 1
            self._pendiente = evento
            self._cond.notify()

    def _ciclo(self) -> None:
        """Intenta enviar el pendiente una vez (el hilo lo repite; las pruebas lo llaman directo)."""
        with self._cond:
            evento, self._pendiente = self._pendiente, None
        if evento is None:
            return
        try:
            r = self._post(self.url, evento)
        except Exception:
            self.conectado = False
            self._reponer(evento)
            return
        if r.status_code >= 500:
            self.conectado = False
            self._reponer(evento)
        elif r.status_code >= 400:
            # El backend respondió, pero rechaza el evento: reintentarlo igual no sirve.
            self.conectado = True
            if not self._aviso_4xx:
                self._aviso_4xx = True
                print(f"[vision] el backend rechazó el evento ({r.status_code}): {r.text}", file=sys.stderr, flush=True)
        else:
            self.conectado = True

    def _reponer(self, evento: dict) -> None:
        """Tras un fallo se reintenta con este evento, salvo que ya haya uno más nuevo."""
        with self._cond:
            if self._pendiente is None:
                self._pendiente = evento
            else:
                self.descartados += 1

    def _bucle(self) -> None:
        while True:
            with self._cond:
                self._cond.wait_for(lambda: self._pendiente is not None or self._parar)
                if self._parar:
                    return
            self._ciclo()
            if not self.conectado:
                with self._cond:
                    self._cond.wait(self.reintento_s)  # un enviar() nuevo despierta antes

    def iniciar(self) -> "Enviador":
        self._hilo = threading.Thread(target=self._bucle, name="enviador", daemon=True)
        self._hilo.start()
        return self

    def detener(self) -> None:
        with self._cond:
            self._parar = True
            self._cond.notify_all()
        if self._hilo:
            self._hilo.join(timeout=TIMEOUT_S + 1)
