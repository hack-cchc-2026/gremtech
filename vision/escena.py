"""Escena de un peligro: foto censurada + profundidad, para la simulación 3D de la app.

Contrato v1.3 (docs/contrato.md, sección 1b), ejemplo en docs/ejemplos/escena.json.

Reglas de privacidad (no cambiar sin acordarlo con el equipo):
- `construir` solo recibe un cuadro YA censurado. El original nunca llega aquí.
- La profundidad se calcula sobre ese cuadro ya censurado (sobre el original dejaba ver lentes y audífonos).
- La escena viaja en su propio POST, nunca dentro del evento `observacion`.

La profundidad tarda segundos en CPU, así que corre en un hilo aparte: el bucle de cámara no se frena.
"""

from __future__ import annotations

import base64
import json
import os
import sys
import threading
import time
from pathlib import Path

import cv2
import numpy as np
import requests

import empresa
import evento
from reglas import OBJETO_A_CODIGO

CODIGOS = frozenset(OBJETO_A_CODIGO.values())  # {"silla", "escalera"}: lo que la simulación sabe dibujar
ESPERA_S = 3.0  # el peligro debe verse seguido este tiempo antes de capturar (criterio, a ajustar)
REPETIR_S = 120.0  # una escena por zona y peligro cada 2 min (criterio)
OLVIDO_S = 1.5  # un peligro que falla en algunos cuadros no reinicia la espera
REINTENTO_S = 2.0  # si el cuadro permitido no trae el peligro, se reintenta este tiempo y luego se descarta (criterio)
CONF_ESCENA = 0.4  # confianza mínima para que un peligro dispare y entre a la escena (criterio; los eventos no cambian)
ANCHO_PROF = 384
CALIDAD_JPG = 80
MODELO_PROF = "depth-anything/Depth-Anything-V2-Small-hf"
NOMBRE_MODELO_PROF = "Depth-Anything-V2-Small"
BACKEND_URL = os.environ.get("BACKEND_URL", "http://localhost:8080")
RUTA = "/api/escenas"
TIMEOUT_S = 15.0


def peligros_de(detecciones) -> list[dict]:
    """Peligros de este cuadro que la simulación sabe dibujar (`codigo`, `confianza`, `caja`), con confianza >= CONF_ESCENA."""
    return [
        {"codigo": OBJETO_A_CODIGO[d.clase], "confianza": round(float(d.conf), 2), "caja": [round(float(v), 1) for v in d.caja]}
        for d in detecciones
        if d.clase in OBJETO_A_CODIGO and float(d.conf) >= CONF_ESCENA
    ]


class Disparador:
    """Decide cuándo vale la pena capturar una escena. Sin modelo ni cámara: se prueba con tiempos."""

    def __init__(self, espera_s: float = ESPERA_S, repetir_s: float = REPETIR_S, olvido_s: float = OLVIDO_S,
                 reintento_s: float = REINTENTO_S):
        self.espera_s, self.repetir_s, self.olvido_s, self.reintento_s = espera_s, repetir_s, olvido_s, reintento_s
        self._intento: dict[tuple, float] = {}  # (zona, codigo) -> primer cuadro permitido que no lo trajo
        self._desde: dict[tuple, float] = {}  # (zona, codigo) -> desde cuándo se ve seguido
        self._visto: dict[tuple, float] = {}  # (zona, codigo) -> última vez que se vio
        self._ultima: dict[tuple, float] = {}  # (zona, codigo) -> última captura

    def evaluar(self, zona: str | None, codigos, t: float) -> list[str]:
        """Códigos a capturar ahora. Sin zona no se captura: el backend no sabría a qué zona asignarla."""
        if zona is None:
            return []
        for codigo in {c for c in codigos if c in CODIGOS}:
            clave = (zona, codigo)
            self._visto[clave] = t
            self._desde.setdefault(clave, t)
        # Mientras dura un reintento (`faltante`), el olvido no borra ese peligro: manda el plazo de 2 s.
        en_reintento = {k for k, inicio in self._intento.items() if t - inicio <= self.reintento_s}
        for clave in [k for k, visto in self._visto.items() if t - visto > self.olvido_s and k not in en_reintento]:
            del self._visto[clave]
            self._desde.pop(clave, None)
            self._intento.pop(clave, None)
        salida = []
        for clave, desde in self._desde.items():
            if clave[0] == zona and t - desde >= self.espera_s and t - self._ultima.get(clave, float("-inf")) >= self.repetir_s:
                self._ultima[clave] = t
                salida.append(clave[1])
        return sorted(salida)

    def cancelar(self, zona: str, codigos) -> None:
        """La escena no se pudo enviar: que el siguiente cuadro vuelva a intentarlo."""
        for codigo in codigos:
            self._ultima.pop((zona, codigo), None)

    def faltante(self, zona: str, codigos, t: float) -> list[str]:
        """El cuadro permitido no trae el peligro que disparó: se reintenta hasta `reintento_s`.

        Pasado ese plazo se descarta sin consumir la espera de 2 min: se olvida cuándo empezó a
        verse, así que volver a disparar exige otros 3 s seguidos. Devuelve los descartados.
        """
        descartados = []
        for codigo in codigos:
            clave = (zona, codigo)
            self._ultima.pop(clave, None)
            if t - self._intento.setdefault(clave, t) > self.reintento_s:
                for d in (self._intento, self._desde, self._visto):
                    d.pop(clave, None)
                descartados.append(codigo)
        return descartados

    def confirmar(self, zona: str, codigos) -> None:
        """La escena quedó pedida con estos peligros."""
        for codigo in codigos:
            self._intento.pop((zona, codigo), None)


def intentar(disparador: Disparador, capturador, zona, peligros: list[dict], permitido: bool,
             cuadro_censurado, fuente: str, t: float) -> list[str]:
    """Decide y pide la escena de este cuadro. Devuelve los códigos pedidos ([] si no se pidió).

    `peligros`: los de este cuadro (`peligros_de`). `permitido`: `main.escena_permitida`.
    Nunca pide una escena con `peligros` vacío: solo entran los peligros que dispararon y
    que este mismo cuadro trae.
    """
    codigos = disparador.evaluar(zona, [p["codigo"] for p in peligros], t)
    if not codigos:
        return []
    if not permitido:
        disparador.cancelar(zona, codigos)  # siluetas viejas: se intenta en el cuadro siguiente
        return []
    elegidos = [p for p in peligros if p["codigo"] in codigos]
    presentes = sorted({p["codigo"] for p in elegidos})
    faltan = [c for c in codigos if c not in presentes]
    if faltan:
        for codigo in disparador.faltante(zona, faltan, t):
            print(f"[vision] escenas: {codigo} en {zona} no volvió a verse en {disparador.reintento_s:.0f} s; descartada",
                  file=sys.stderr, flush=True)
    if not elegidos:
        return []
    if not capturador.pedir(cuadro_censurado, elegidos, zona, fuente):
        disparador.cancelar(zona, presentes)  # el hilo está ocupado
        return []
    disparador.confirmar(zona, presentes)
    return presentes


class Profundidad:
    """Profundidad relativa con Depth Anything V2 Small (transformers). Se carga al primer uso."""

    def __init__(self, modelo: str | None = None):
        self.modelo = modelo or os.environ.get("VISION_MODELO_PROF") or MODELO_PROF
        self._pipe = None

    def __call__(self, bgr: np.ndarray) -> np.ndarray:
        if self._pipe is None:
            from transformers import pipeline  # import tardío: solo con --escenas

            self._pipe = pipeline("depth-estimation", model=self.modelo, device=-1)
        from PIL import Image

        salida = self._pipe(Image.fromarray(cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)))
        return salida["predicted_depth"].squeeze().cpu().numpy().astype(np.float32)


def _b64(extension: str, imagen: np.ndarray, parametros=()) -> str:
    ok, buf = cv2.imencode(extension, imagen, list(parametros))
    if not ok:
        raise ValueError(f"no pude codificar la imagen como {extension}")
    return base64.b64encode(buf).decode("ascii")


def construir(cuadro_censurado: np.ndarray, peligros: list[dict], zona: str, fuente: str, profundidad, ts: str | None = None,
              camara: str | None = None) -> dict:
    """Escena lista para enviar. `profundidad(bgr) -> mapa float` (más alto = más cerca).

    `camara`: la de `--camara`, igual que en el evento; sin ella, `VISION_CAMARA` o cam-01.
    """
    alto, ancho = cuadro_censurado.shape[:2]
    d = profundidad(cuadro_censurado)
    ancho_p = min(ANCHO_PROF, ancho)
    alto_p = max(1, round(ancho_p * alto / ancho))
    d = cv2.resize(d, (ancho_p, alto_p), interpolation=cv2.INTER_AREA)
    lo, hi = np.percentile(d, 1), np.percentile(d, 99)
    d8 = (np.clip((d - lo) / (hi - lo + 1e-6), 0, 1) * 255).astype(np.uint8)
    return {
        "tipo": "escena",
        "ts": ts or evento.marca_tiempo(),
        "camara": camara or evento.CAMARA,
        "fuente": fuente,
        "zona": zona,
        "ancho": ancho,
        "alto": alto,
        "fondo_jpg": _b64(".jpg", cuadro_censurado, (cv2.IMWRITE_JPEG_QUALITY, CALIDAD_JPG)),
        "profundidad_png": _b64(".png", d8),
        "profundidad_ancho": ancho_p,
        "profundidad_alto": alto_p,
        "peligros": peligros,
        "modelo_profundidad": NOMBRE_MODELO_PROF,
        "ilustrativa": True,
    }


class Capturador:
    """Recibe cuadros ya censurados y, en un hilo, calcula la profundidad, guarda y envía la escena.

    Un solo trabajo a la vez: si el hilo sigue ocupado, el pedido nuevo se descarta (y el disparador reintenta).
    """

    def __init__(self, profundidad, backend_url: str | None = None, carpeta: str | None = None, post=None,
                 enviar: bool = True, al_fallar=None, camara: str | None = None):
        self.profundidad = profundidad
        self.camara = camara  # la de --camara: la escena y el evento dicen la misma cámara
        self.url = (backend_url or BACKEND_URL).rstrip("/") + RUTA
        self.carpeta = Path(carpeta) if carpeta else None
        if self.carpeta:
            self.carpeta.mkdir(parents=True, exist_ok=True)
        self._post = post or (lambda url, escena: requests.post(url, json=escena, headers=empresa.cabeceras(), timeout=TIMEOUT_S))
        self.enviar = enviar
        self.al_fallar = al_fallar  # al_fallar(zona, codigos)
        self._trabajo = None
        self._cond = threading.Condition()
        self._parar = False
        self._hilo: threading.Thread | None = None
        self.hechas = 0
        self.omitidas = 0
        self.ultimo_error: str | None = None
        self._avisos: set[str] = set()

    def pedir(self, cuadro_censurado: np.ndarray, peligros: list[dict], zona: str, fuente: str) -> bool:
        """Copia el cuadro ya censurado y lo deja para el hilo. False si el hilo está ocupado o no hay peligros."""
        if not peligros:
            return False  # una escena sin peligros no se envía ni se guarda
        trabajo = (cuadro_censurado.copy(), peligros, zona, fuente, evento.marca_tiempo())
        with self._cond:
            if self._trabajo is not None:
                self.omitidas += 1
                return False
            self._trabajo = trabajo
            self._cond.notify()
        return True

    def _avisar(self, clave: str, mensaje: str) -> None:
        self.ultimo_error = mensaje
        if clave not in self._avisos:  # una vez por tipo de problema: no inundar la consola
            self._avisos.add(clave)
            print(f"[vision] escenas: {mensaje}", file=sys.stderr, flush=True)

    def procesar_pendiente(self) -> bool:
        """Hace el trabajo pendiente, si hay (el hilo lo repite; las pruebas lo llaman directo)."""
        with self._cond:
            trabajo, self._trabajo = self._trabajo, None
        if trabajo is None:
            return False
        cuadro, peligros, zona, fuente, ts = trabajo
        codigos = [p["codigo"] for p in peligros]
        try:
            escena = construir(cuadro, peligros, zona, fuente, self.profundidad, ts, camara=self.camara)
        except Exception as e:
            self._avisar("profundidad", f"no pude calcular la profundidad ({type(e).__name__}: {e})")
            self._fallar(zona, codigos)
            return True
        if self.carpeta:
            (self.carpeta / f"escena_{ts.replace(':', '').replace('.', '_')}_{zona}.json").write_text(
                json.dumps(escena), encoding="utf-8")
        if self.enviar:
            try:
                r = self._post(self.url, escena)
            except Exception as e:
                self._avisar("conexion", f"el backend no responde ({type(e).__name__}); reintento con el siguiente peligro")
                self._fallar(zona, codigos)
                return True
            if r.status_code in (404, 405):
                self._avisar("sin_ruta", f"el backend no tiene {RUTA} ({r.status_code}); ¿falta la rama con el contrato v1.3?")
                self._fallar(zona, codigos)
                return True
            if r.status_code >= 400:
                self._avisar(f"http{r.status_code}", f"el backend rechazó la escena ({r.status_code}): {r.text[:200]}")
                return True  # reintentar igual no sirve; se queda sin reintento
        self.hechas += 1
        return True

    def _fallar(self, zona: str, codigos) -> None:
        if self.al_fallar:
            self.al_fallar(zona, codigos)

    def _bucle(self) -> None:
        while True:
            with self._cond:
                self._cond.wait_for(lambda: self._trabajo is not None or self._parar)
                if self._parar:
                    return
            self.procesar_pendiente()

    def iniciar(self) -> "Capturador":
        self._hilo = threading.Thread(target=self._bucle, name="escenas", daemon=True)
        self._hilo.start()
        return self

    def detener(self) -> None:
        with self._cond:
            self._parar = True
            self._cond.notify_all()
        if self._hilo:
            self._hilo.join(timeout=TIMEOUT_S + 5)
