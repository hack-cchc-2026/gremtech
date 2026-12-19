"""Genera docs/ejemplos/escena.json: una escena SINTÉTICA para desarrollar la simulación sin cámara.

Es un cuarto dibujado por computador (piso con baldosas, paredes y una silla). No hay fotos reales
ni personas, así que puede vivir en el repo público. La profundidad es exacta, no estimada.

Uso (desde la raíz del repo, con numpy y opencv): python docs/generar_escena_ejemplo.py
"""

import json
import sys
from pathlib import Path

import cv2
import numpy as np

RAIZ = Path(__file__).resolve().parent
sys.path.insert(0, str(RAIZ.parent / "vision"))
import escena  # noqa: E402

W, H = 640, 360
HFOV = np.radians(70)
F = (W / 2) / np.tan(HFOV / 2)
ALTURA_CAMARA = 1.5  # m sobre el piso
TECHO = 1.3  # m sobre la cámara
FONDO = 8.0
LADO = 3.2
SILLA_X, SILLA_Z = 0.5, -4.6  # posición de la silla en el piso (x a la derecha, z hacia el fondo)


def cajas_silla():
    """(mín, máx, color BGR) en coordenadas con la cámara en el origen. Mismo modelo que la simulación."""
    y0 = -ALTURA_CAMARA
    def caja(x0, x1, ya, yb, z0, z1, color):
        return (np.array([SILLA_X + x0, y0 + ya, SILLA_Z + z0]), np.array([SILLA_X + x1, y0 + yb, SILLA_Z + z1]), color)
    asiento, metal = (150, 120, 90), (45, 45, 48)
    cajas = [caja(-0.21, 0.21, 0.43, 0.475, -0.21, 0.21, asiento), caja(-0.21, 0.21, 0.475, 0.925, -0.23, -0.19, asiento)]
    for sx in (-0.18, 0.18):
        for sz in (-0.18, 0.18):
            cajas.append(caja(sx - 0.02, sx + 0.02, 0.0, 0.43, sz - 0.02, sz + 0.02, metal))
    return cajas


def renderizar():
    u, v = np.meshgrid(np.arange(W) + 0.5, np.arange(H) + 0.5)
    d = np.stack([(u - W / 2) / F, -(v - H / 2) / F, -np.ones_like(u)], axis=-1)
    inf = np.float32(1e9)
    t_mejor = np.full((H, W), inf, np.float32)
    color = np.zeros((H, W, 3), np.float32)
    es_silla = np.zeros((H, W), bool)

    def usar(t, valido, pintar, silla=False):
        nonlocal t_mejor, color, es_silla
        mejor = valido & (t > 0) & (t < t_mejor)
        t_mejor = np.where(mejor, t, t_mejor)
        color = np.where(mejor[..., None], pintar, color)
        es_silla = np.where(mejor, silla, es_silla)

    with np.errstate(divide="ignore", invalid="ignore"):
        # Piso, con baldosas de 0,6 m
        t = -ALTURA_CAMARA / d[..., 1]
        px, pz = t * d[..., 0], t * d[..., 2]
        baldosa = ((np.floor(px / 0.6) + np.floor(pz / 0.6)) % 2).astype(np.float32)
        tono = (0.82 + 0.18 * baldosa)[..., None]
        usar(t, d[..., 1] < 0, tono * np.array([165, 170, 172], np.float32))
        # Techo
        usar(TECHO / d[..., 1], d[..., 1] > 0, np.array([235, 235, 235], np.float32))
        # Fondo
        usar(np.full((H, W), FONDO, np.float32), np.ones((H, W), bool), np.array([150, 190, 215], np.float32))
        # Paredes laterales
        for signo, c in ((-1, [110, 140, 165]), (1, [125, 155, 180])):
            t = signo * LADO / d[..., 0]
            z = t * d[..., 2]
            usar(t, (d[..., 0] * signo > 0) & (-z < FONDO), np.array(c, np.float32))
        # Silla
        for minimo, maximo, c in cajas_silla():
            t1, t2 = minimo / d, maximo / d
            entrada = np.max(np.minimum(t1, t2), axis=-1)
            salida = np.min(np.maximum(t1, t2), axis=-1)
            golpe = (entrada <= salida) & (salida > 0)
            usar(np.where(entrada > 0, entrada, salida), golpe, np.array(c, np.float32), silla=True)

    sombra = np.clip(1.15 - t_mejor / 14.0, 0.45, 1.0)[..., None]
    imagen = np.clip(color * sombra, 0, 255).astype(np.uint8)
    return imagen, t_mejor, es_silla


def main():
    imagen, t, es_silla = renderizar()
    ys, xs = np.nonzero(es_silla)
    caja = [round(float(xs.min()), 1), round(float(ys.min()), 1), round(float(xs.max() + 1), 1), round(float(ys.max() + 1), 1)]
    peligros = [{"codigo": "silla", "confianza": 0.85, "caja": caja}]
    ejemplo = escena.construir(imagen, peligros, "Z-B", "webcam", lambda bgr: (1.0 / t).astype(np.float32), ts="2026-12-19T10:00:00.000-03:00")
    ejemplo["modelo_profundidad"] = "sintetica"
    ejemplo["es_ejemplo"] = True
    (RAIZ / "ejemplos" / "escena.json").write_text(json.dumps(ejemplo, indent=1), encoding="utf-8")
    print("escena.json:", (RAIZ / "ejemplos" / "escena.json").stat().st_size // 1024, "KB; silla en", caja)


if __name__ == "__main__":
    main()
