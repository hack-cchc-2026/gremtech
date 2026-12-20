"""Cliente HTTP para consulta de QR y escucha WebSocket de consentimientos en /ws/obra."""

from __future__ import annotations

import asyncio
import json
import os
import sys
import threading
import urllib.parse
from typing import Callable

import requests

import empresa

BACKEND_URL = os.environ.get("BACKEND_URL", "http://localhost:8080")
RUTA_CONSULTAR = "/api/qr/consultar"
RUTA_CONSULTAR_LOTE = "/api/qr/consultar-lote"
RUTA_WS = "/ws/obra"


def _fail_closed_item(codigo: str) -> dict:
    return {
        "codigo_consultado": codigo,
        "valido": False,
        "encontrado": False,
        "consentimiento_vigente": False,
        "censurar": True,
        "offline": True,
    }


def _construir_ws_url(backend_url: str, camara: str) -> str:
    base = backend_url.rstrip("/")
    if base.startswith("https://"):
        base = "wss://" + base[len("https://") :]
    elif base.startswith("http://"):
        base = "ws://" + base[len("http://") :]
    query = urllib.parse.urlencode({"cliente": "vision", "camara": camara})
    return empresa.en_url(f"{base}{RUTA_WS}?{query}")  # v1.4: /ws/obra?...&empresa=EMP-01


class ClienteQR:
    """Consulta individual y por lote contra /api/qr/consultar* con respuesta fail-closed."""

    def __init__(
        self,
        backend_url: str | None = None,
        camara: str | None = None,
        timeout_s: float = 2.0,
    ):
        self.backend_url = (backend_url or BACKEND_URL).rstrip("/")
        self.camara = (camara or os.environ.get("VISION_CAMARA", "cam-01")).strip() or "cam-01"
        self.timeout_s = timeout_s

    def consultar(self, codigo: str) -> dict:
        url = self.backend_url + RUTA_CONSULTAR
        try:
            r = requests.get(
                url,
                params={"codigo": codigo, "camara": self.camara},
                headers=empresa.cabeceras({"X-Camara": self.camara}),
                timeout=self.timeout_s,
            )
            if r.status_code >= 400:
                return _fail_closed_item(codigo)
            datos = r.json()
            if not isinstance(datos, dict):
                return _fail_closed_item(codigo)
            return datos
        except Exception:
            return _fail_closed_item(codigo)

    def consultar_lote(self, codigos: list[str]) -> dict:
        lista = list(codigos)
        url = self.backend_url + RUTA_CONSULTAR_LOTE
        try:
            r = requests.post(
                url,
                params={"camara": self.camara},
                headers=empresa.cabeceras({"X-Camara": self.camara}),
                json={"codigos": lista},
                timeout=self.timeout_s,
            )
            if r.status_code >= 400:
                return self._fail_closed_lote(lista)
            datos = r.json()
            if not isinstance(datos, dict):
                return self._fail_closed_lote(lista)
            return datos
        except Exception:
            return self._fail_closed_lote(lista)

    @staticmethod
    def _fail_closed_lote(codigos: list[str]) -> dict:
        return {
            "offline": True,
            "total": len(codigos),
            "validos": 0,
            "trabajadores_autorizados": 0,
            "trabajadores_censurados": 0,
            "resultados": [_fail_closed_item(c) for c in codigos],
        }


class EscuchaConsentimientosWS:
    """Escucha push `tipo: "consentimiento"` en WS /ws/obra desde un hilo daemon."""

    def __init__(
        self,
        backend_url: str | None = None,
        camara: str | None = None,
        on_consentimiento: Callable[[dict], object] | None = None,
        backoff_inicial_s: float = 1.0,
        backoff_max_s: float = 15.0,
    ):
        base = (backend_url or BACKEND_URL).rstrip("/")
        self.camara = (camara or os.environ.get("VISION_CAMARA", "cam-01")).strip() or "cam-01"
        self._ws_url = _construir_ws_url(base, self.camara)
        self._on_consentimiento = on_consentimiento
        self.backoff_inicial_s = max(0.05, backoff_inicial_s)
        self.backoff_max_s = max(self.backoff_inicial_s, backoff_max_s)
        self._conectado = False
        self._avisado_sin_ws = False
        self._parar = threading.Event()
        self._lock = threading.Lock()
        self._loop: asyncio.AbstractEventLoop | None = None
        self._stop_async: asyncio.Event | None = None
        self._hilo: threading.Thread | None = None

    @property
    def ws_url(self) -> str:
        return self._ws_url

    @property
    def conectado(self) -> bool:
        return self._conectado

    def _avisar_sin_websockets(self) -> None:
        if not self._avisado_sin_ws:
            self._avisado_sin_ws = True
            print(
                "[vision] ws: librería 'websockets' no disponible; continúo solo con polling HTTP",
                file=sys.stderr,
                flush=True,
            )

    def _procesar_mensaje(self, raw) -> None:
        if isinstance(raw, bytes):
            raw = raw.decode("utf-8", errors="ignore")
        if not isinstance(raw, str):
            return
        try:
            msg = json.loads(raw)
        except ValueError:
            return
        if isinstance(msg, dict) and msg.get("tipo") == "consentimiento" and self._on_consentimiento is not None:
            try:
                self._on_consentimiento(msg)
            except Exception as e:
                print(
                    f"[vision] ws: error al aplicar evento de consentimiento ({type(e).__name__}: {e})",
                    file=sys.stderr,
                    flush=True,
                )

    async def _correr(self, websockets_mod) -> None:
        loop = asyncio.get_running_loop()
        stop_async = asyncio.Event()
        with self._lock:
            self._loop = loop
            self._stop_async = stop_async
            if self._parar.is_set():
                stop_async.set()

        backoff = self.backoff_inicial_s
        try:
            while not self._parar.is_set() and not stop_async.is_set():
                try:
                    async with websockets_mod.connect(self._ws_url, additional_headers=empresa.cabeceras()) as ws:
                        self._conectado = True
                        backoff = self.backoff_inicial_s
                        while not self._parar.is_set() and not stop_async.is_set():
                            recv_task = asyncio.create_task(ws.recv())
                            stop_task = asyncio.create_task(stop_async.wait())
                            done, pending = await asyncio.wait(
                                (recv_task, stop_task),
                                return_when=asyncio.FIRST_COMPLETED,
                            )
                            for task in pending:
                                task.cancel()
                            if pending:
                                await asyncio.gather(*pending, return_exceptions=True)
                            if stop_task in done:
                                break
                            raw = recv_task.result()
                            self._procesar_mensaje(raw)
                except asyncio.CancelledError:
                    break
                except Exception:
                    pass
                finally:
                    self._conectado = False

                if self._parar.is_set() or stop_async.is_set():
                    break
                try:
                    await asyncio.wait_for(stop_async.wait(), timeout=backoff)
                except asyncio.TimeoutError:
                    pass
                backoff = min(backoff * 2.0, self.backoff_max_s)
        finally:
            self._conectado = False
            with self._lock:
                self._loop = None
                self._stop_async = None

    def _bucle(self) -> None:
        try:
            import websockets
        except ImportError:
            self._avisar_sin_websockets()
            return
        try:
            asyncio.run(self._correr(websockets))
        except Exception as e:
            print(
                f"[vision] ws: escucha detenida por error ({type(e).__name__}: {e})",
                file=sys.stderr,
                flush=True,
            )

    def iniciar(self) -> "EscuchaConsentimientosWS":
        with self._lock:
            if self._hilo and self._hilo.is_alive():
                return self
            self._parar.clear()
            self._hilo = threading.Thread(target=self._bucle, name="consentimientos-ws", daemon=True)
            self._hilo.start()
        return self

    def detener(self) -> None:
        self._parar.set()
        with self._lock:
            loop = self._loop
            stop_async = self._stop_async
            hilo = self._hilo
        if loop is not None and stop_async is not None:
            try:
                loop.call_soon_threadsafe(stop_async.set)
            except RuntimeError:
                pass
        if hilo is not None:
            hilo.join(timeout=3.0)
        self._conectado = False
