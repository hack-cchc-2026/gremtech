"""Consentimientos vigentes: GET {BACKEND_URL}/api/consentimientos/vigentes cada 10 s."""

from __future__ import annotations

import json
import os
import sys
import threading
import time
from pathlib import Path
from typing import Callable

import requests

import empresa

BACKEND_URL = os.environ.get("BACKEND_URL", "http://localhost:8080")
RUTA = "/api/consentimientos/vigentes"
INTERVALO_S = 10.0
TIMEOUT_S = 3.0
EJEMPLO = Path(__file__).resolve().parents[1] / "docs" / "ejemplos" / "consentimientos_vigentes.json"


def _ttl_por_defecto() -> float | None:
    raw = os.environ.get("VISION_CONSENTIMIENTO_TTL_S")
    if raw is None or not raw.strip():
        return 120.0
    try:
        val = float(raw)
    except ValueError:
        return 120.0
    return val if val > 0 else None


_DEFAULT_TTL: float | None = _ttl_por_defecto()


def _normalizar_id(raw: str) -> str:
    tid = raw.strip().upper()
    if tid.startswith("TRAB:"):
        tid = tid[5:].strip()
    return tid


def _codigos(datos) -> frozenset[str]:
    codigos = datos["codigos"]
    if not isinstance(codigos, list) or not all(isinstance(c, str) for c in codigos):
        raise ValueError("`codigos` debe ser una lista de textos")
    return frozenset(c.strip().upper() for c in codigos)


def _roles(datos) -> dict[str, str]:
    if not isinstance(datos, dict):
        return {}
    trabajadores = datos.get("trabajadores")
    if not isinstance(trabajadores, list):
        return {}
    salida: dict[str, str] = {}
    for item in trabajadores:
        if not isinstance(item, dict):
            continue
        tid = item.get("id")
        rol = item.get("rol")
        if isinstance(tid, str) and isinstance(rol, str):
            tid_norm = _normalizar_id(tid)
            rol_norm = rol.strip()
            if tid_norm and rol_norm:
                salida[tid_norm] = rol_norm
    return salida


def _parse_int(valor) -> int | None:
    if isinstance(valor, bool) or valor is None:
        return None
    if isinstance(valor, int):
        return valor
    if isinstance(valor, str):
        texto = valor.strip()
        if not texto:
            return None
        try:
            return int(texto)
        except ValueError:
            return None
    return None


def _parse_version(header_val, body_val) -> int | None:
    ver = _parse_int(header_val)
    if ver is not None:
        return ver
    return _parse_int(body_val)


class Consentimientos:
    """Set de códigos vigentes ("TRAB:W-001"), seguro para hilos.

    Mientras no haya una primera respuesta, el set está vacío y todos se censuran.
    Si el backend no responde:
      - y nunca respondió, la lista queda vacía (todos censurados), salvo con `usar_ejemplo`
        (--consentimientos-ejemplo), que usa `docs/ejemplos/consentimientos_vigentes.json`;
      - y ya había respondido, se mantiene su última lista mientras no venza
        `ttl_fail_closed_s` (fail-closed: vencido el TTL devuelve vacío y roles `{}`).
    El aviso por stderr sale una sola vez por caída.
    """

    def __init__(
        self,
        backend_url: str | None = None,
        intervalo_s: float = INTERVALO_S,
        respaldo: Path = EJEMPLO,
        obtener: Callable[[], dict] | None = None,
        usar_ejemplo: bool = False,
        camara: str | None = None,
        incluir_detalle: bool = True,
        ttl_fail_closed_s: float | None = _DEFAULT_TTL,
        reloj: Callable[[], float] = time.monotonic,
    ):
        self.url = (backend_url or BACKEND_URL).rstrip("/") + RUTA
        self.intervalo_s = intervalo_s
        self.respaldo = respaldo
        self.usar_ejemplo = usar_ejemplo  # solo con --consentimientos-ejemplo
        self.camara = (camara or os.environ.get("VISION_CAMARA", "cam-01")).strip() or "cam-01"
        self.incluir_detalle = incluir_detalle
        self.ttl_fail_closed_s = ttl_fail_closed_s
        self._reloj = reloj
        self._usa_http_real = obtener is None
        self._obtener = obtener or self._get
        self._lock = threading.Lock()
        self._vigentes: frozenset[str] = frozenset()
        self._roles: dict[str, str] = {}
        self._etag: str | None = None
        self._version: int = 0
        self._backend_respondio = False
        self._ultimo_exito_t: float | None = None
        self._avisado = False
        self._parar = threading.Event()
        self._hilo: threading.Thread | None = None

    def _ttl_expirado_locked(self) -> bool:
        return (
            self._backend_respondio
            and self.ttl_fail_closed_s is not None
            and self.ttl_fail_closed_s > 0
            and self._ultimo_exito_t is not None
            and (self._reloj() - self._ultimo_exito_t) > self.ttl_fail_closed_s
        )

    def vigentes(self) -> frozenset[str]:
        with self._lock:
            if self._ttl_expirado_locked():
                return frozenset()
            return self._vigentes

    def roles(self) -> dict[str, str]:
        with self._lock:
            if self._ttl_expirado_locked():
                return {}
            return dict(self._roles)

    def rol_de(self, trabajador_id: str) -> str | None:
        if not isinstance(trabajador_id, str):
            return None
        tid = _normalizar_id(trabajador_id)
        if not tid:
            return None
        return self.roles().get(tid)

    def version(self) -> int:
        with self._lock:
            return self._version

    def etag(self) -> str | None:
        with self._lock:
            return self._etag

    def contiene(self, codigo: str) -> bool:
        return codigo in self.vigentes()

    def _http_get_con_meta(self) -> tuple[int, dict | None, str | None, int | None, str | None]:
        params = {"camara": self.camara}
        if self.incluir_detalle:
            params["incluir_detalle"] = "true"
        headers = empresa.cabeceras({"X-Camara": self.camara})
        with self._lock:
            etag_enviado = self._etag
        if etag_enviado:
            headers["If-None-Match"] = etag_enviado
        r = requests.get(self.url, params=params, headers=headers, timeout=TIMEOUT_S)
        if r.status_code == 304:
            return 304, None, None, None, etag_enviado
        if 200 <= r.status_code < 300:
            datos = r.json()
            if not isinstance(datos, dict):
                raise ValueError("la respuesta de consentimientos debe ser un objeto JSON")
            etag_resp = r.headers.get("ETag")
            ver_http = _parse_version(r.headers.get("X-Consentimiento-Version"), datos.get("version"))
            return r.status_code, datos, etag_resp, ver_http, etag_enviado
        r.raise_for_status()
        raise RuntimeError(f"estado HTTP inesperado: {r.status_code}")

    def _get(self) -> dict | None:
        status, datos, etag_resp, ver_http, etag_enviado = self._http_get_con_meta()
        if status == 304:
            with self._lock:
                self._backend_respondio = True
                self._ultimo_exito_t = self._reloj()
                self._avisado = False
            return None
        assert datos is not None
        _codigos(datos)
        with self._lock:
            if ver_http is not None and self._version > ver_http:
                return None
            if etag_resp is not None:
                self._etag = etag_resp
            if ver_http is not None:
                self._version = ver_http
        return datos

    def aplicar_evento_ws(self, msg: dict) -> bool:
        """Aplica un mensaje push `tipo: "consentimiento"` de WS /ws/obra."""
        if not isinstance(msg, dict) or msg.get("tipo") != "consentimiento":
            return False
        codigos_lista = msg.get("codigos_vigentes")
        if not isinstance(codigos_lista, list) or not all(isinstance(c, str) for c in codigos_lista):
            return False
        ver_ws = msg.get("version")
        es_ver_valida = isinstance(ver_ws, int) and not isinstance(ver_ws, bool)
        nuevos_codigos = frozenset(c.strip().upper() for c in codigos_lista)

        recuperado = False
        with self._lock:
            if es_ver_valida and self._version > 0 and ver_ws < self._version:
                return False
            self._vigentes = nuevos_codigos
            trabajador = msg.get("trabajador")
            if isinstance(trabajador, str) and trabajador.strip():
                tid = _normalizar_id(trabajador)
                accion = msg.get("accion")
                consent = msg.get("consentimiento")
                if tid:
                    if consent is False or accion == "revocado":
                        self._roles.pop(tid, None)
                    elif consent is True or accion in ("otorgado", "actualizado"):
                        rol = msg.get("rol")
                        if isinstance(rol, str) and rol.strip():
                            self._roles[tid] = rol.strip()
            self._roles = {tid: rol for tid, rol in self._roles.items() if f"TRAB:{tid}" in self._vigentes}
            self._etag = None
            if es_ver_valida:
                self._version = ver_ws
            self._backend_respondio = True
            self._ultimo_exito_t = self._reloj()
            if self._avisado:
                self._avisado = False
                recuperado = True

        if recuperado:
            print(f"[vision] consentimientos: conexión recuperada vía WebSocket", file=sys.stderr, flush=True)
        return True

    def _aplicar_http_atomico(self, status: int, datos: dict | None, etag_resp: str | None, ver_http: int | None, etag_enviado: str | None) -> None:
        recuperado = False
        if status == 304:
            with self._lock:
                if etag_enviado is not None and self._etag != etag_enviado:
                    return
                self._backend_respondio = True
                self._ultimo_exito_t = self._reloj()
                if self._avisado:
                    self._avisado = False
                    recuperado = True
        else:
            assert datos is not None
            nuevos = _codigos(datos)
            nuevos_roles = _roles(datos)
            with self._lock:
                if ver_http is not None and self._version > ver_http:
                    return
                self._vigentes = nuevos
                self._roles = nuevos_roles
                if etag_resp is not None:
                    self._etag = etag_resp
                if ver_http is not None:
                    self._version = ver_http
                self._backend_respondio = True
                self._ultimo_exito_t = self._reloj()
                if self._avisado:
                    self._avisado = False
                    recuperado = True
        if recuperado:
            print(f"[vision] consentimientos: conexión recuperada en {self.url}", file=sys.stderr, flush=True)

    def consultar(self) -> None:
        """Una consulta; la usa el hilo y se puede llamar directo en pruebas."""
        try:
            if self._usa_http_real and self._obtener == self._get:
                status, datos, etag_resp, ver_http, etag_enviado = self._http_get_con_meta()
                self._aplicar_http_atomico(status, datos, etag_resp, ver_http, etag_enviado)
                return

            respuesta = self._obtener()
            if respuesta is None:
                recuperado = False
                with self._lock:
                    self._backend_respondio = True
                    self._ultimo_exito_t = self._reloj()
                    if self._avisado:
                        self._avisado = False
                        recuperado = True
                if recuperado:
                    print(f"[vision] consentimientos: conexión recuperada en {self.url}", file=sys.stderr, flush=True)
                return

            nuevos = _codigos(respuesta)
            nuevos_roles = _roles(respuesta)
            ver = _parse_int(respuesta.get("version")) if isinstance(respuesta, dict) else None
            recuperado = False
            with self._lock:
                if ver is not None and self._version > ver:
                    return
                self._vigentes = nuevos
                self._roles = nuevos_roles
                if ver is not None:
                    self._version = ver
                self._backend_respondio = True
                self._ultimo_exito_t = self._reloj()
                if self._avisado:
                    self._avisado = False
                    recuperado = True
            if recuperado:
                print(f"[vision] consentimientos: conexión recuperada en {self.url}", file=sys.stderr, flush=True)
            return
        except Exception as e:
            with self._lock:
                debe_avisar = not self._avisado
                if debe_avisar:
                    self._avisado = True
                ya_respondio = self._backend_respondio
            if debe_avisar:
                if ya_respondio:
                    que = "mantengo la última lista recibida"
                elif self.usar_ejemplo:
                    que = f"uso {self.respaldo.name}"
                else:
                    que = "no hay consentimientos vigentes: todos se censuran"
                print(
                    f"[vision] consentimientos: el backend no responde en {self.url} ({type(e).__name__}); {que}",
                    file=sys.stderr,
                    flush=True,
                )
            if ya_respondio or not self.usar_ejemplo:
                return
            try:
                datos_respaldo = json.loads(self.respaldo.read_text(encoding="utf-8"))
                nuevos = _codigos(datos_respaldo)
                nuevos_roles = _roles(datos_respaldo)
            except Exception as e2:  # sin respaldo legible el set queda como está: todos censurados
                print(f"[vision] consentimientos: no pude leer {self.respaldo} ({e2})", file=sys.stderr, flush=True)
                return
            with self._lock:
                if not self._backend_respondio:
                    self._vigentes = nuevos
                    self._roles = nuevos_roles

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
