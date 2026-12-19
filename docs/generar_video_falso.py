"""Genera docs/ejemplos/video_falso/cuadro_0.jpg ... cuadro_9.jpg: video SINTÉTICO para vision/video_falso.py.

Una obra dibujada por computador (cielo, losa a medio construir, grúa, conos, bloques y una silla) con
bloques pixelados que imitan personas ya censuradas. No hay fotos reales ni personas, así que puede
vivir en el repo público. Cada cuadro lleva en grande su décima de segundo (0 a 9): video_falso.py
entrega el cuadro de la décima actual, así se ve que el video avanza (la hora completa va en X-Ts).

Uso (desde la raíz del repo, con numpy y opencv): python docs/generar_video_falso.py
"""

from pathlib import Path

import cv2
import numpy as np

SALIDA = Path(__file__).resolve().parent / "ejemplos" / "video_falso"
W, H = 640, 480
CUADROS = 10
CALIDAD = 75  # la misma de vision/video.py
HORIZONTE = 250
FUENTE = cv2.FONT_HERSHEY_SIMPLEX


def fondo():
    img = np.zeros((H, W, 3), np.uint8)
    # Cielo: degradado de celeste a casi blanco.
    for y in range(HORIZONTE):
        a = y / HORIZONTE
        img[y] = (int(235 - 25 * a), int(200 + 30 * a), int(150 + 80 * a))
    # Suelo de tierra con un camino de hormigón en perspectiva.
    img[HORIZONTE:] = (110, 135, 160)
    camino = np.array([[250, HORIZONTE], [390, HORIZONTE], [560, H], [80, H]], np.int32)
    cv2.fillPoly(img, [camino], (170, 172, 175))
    for y in range(HORIZONTE + 10, H, 22):  # juntas del hormigón
        a = (y - HORIZONTE) / (H - HORIZONTE)
        cv2.line(img, (int(250 - 170 * a), y), (int(390 + 170 * a), y), (150, 152, 155), 1)
    # Edificio en obra gruesa: pilares y losas grises, con un piso sin terminar.
    for piso in range(4):
        y = HORIZONTE - 20 - piso * 45
        cv2.rectangle(img, (20, y - 6), (230, y), (150, 150, 150), -1)
        if piso < 3:
            for x in (25, 95, 165, 222):
                cv2.rectangle(img, (x, y - 45), (x + 8, y - 6), (135, 135, 135), -1)
    # Andamio azul al costado del edificio.
    for x in (232, 262):
        cv2.line(img, (x, HORIZONTE), (x, 70), (160, 90, 40), 2)
    for y in range(HORIZONTE, 70, -30):
        cv2.line(img, (232, y), (262, y), (160, 90, 40), 2)
        cv2.line(img, (232, y), (262, y - 30), (160, 90, 40), 1)
    # Grúa torre amarilla a la derecha.
    cv2.rectangle(img, (520, 40), (532, HORIZONTE), (0, 190, 240), -1)
    for y in range(50, HORIZONTE, 18):
        cv2.line(img, (520, y), (532, y + 18), (0, 140, 190), 1)
    cv2.rectangle(img, (330, 38), (630, 48), (0, 190, 240), -1)
    cv2.line(img, (526, 10), (360, 38), (60, 60, 60), 1)
    cv2.line(img, (526, 10), (626, 38), (60, 60, 60), 1)
    cv2.line(img, (420, 48), (420, 120), (60, 60, 60), 1)  # cable con su carga
    cv2.rectangle(img, (405, 120), (435, 140), (60, 100, 160), -1)
    # Conos y un pallet de bloques.
    for x, y in ((120, 410), (470, 330), (300, 300)):
        cv2.fillPoly(img, [np.array([[x, y - 28], [x - 10, y], [x + 10, y]], np.int32)], (0, 110, 255))
        cv2.line(img, (x - 5, y - 13), (x + 5, y - 13), (255, 255, 255), 3)
    cv2.rectangle(img, (440, 380), (540, 392), (70, 110, 150), -1)
    for fila in range(3):
        for col in range(4):
            x, y = 444 + col * 24, 356 - fila * 13 + 24
            cv2.rectangle(img, (x, y - 12), (x + 22, y), (90, 90, 170), -1)
            cv2.rectangle(img, (x, y - 12), (x + 22, y), (60, 60, 120), 1)
    # La silla (el "objeto peligroso" de la demo), en medio del camino.
    madera, metal = (60, 100, 150), (50, 50, 55)
    cv2.rectangle(img, (330, 352), (382, 360), madera, -1)        # asiento
    cv2.rectangle(img, (330, 300), (338, 352), madera, -1)        # respaldo
    cv2.rectangle(img, (330, 300), (382, 308), madera, -1)
    for x in (332, 378):
        cv2.line(img, (x, 360), (x, 392), metal, 3)
    for x in (342, 368):
        cv2.line(img, (x, 360), (x - 2, 384), metal, 3)
    return img


def persona_censurada(img, x, y, alto):
    """Dibuja una silueta con casco y chaleco y la pixela como la censura (bloques de ~1/6 del alto)."""
    ancho = alto // 3
    x1, y1, x2, y2 = x - ancho // 2 - 4, y - alto - 4, x + ancho // 2 + 4, y
    cv2.ellipse(img, (x, y - alto * 3 // 5), (ancho // 2, alto * 2 // 5), 0, 0, 360, (0, 120, 255), -1)  # chaleco
    cv2.circle(img, (x, y - alto * 7 // 8), alto // 9, (120, 160, 200), -1)  # cabeza
    cv2.ellipse(img, (x, y - alto * 15 // 16), (alto // 8, alto // 14), 0, 180, 360, (0, 220, 255), -1)  # casco
    cv2.rectangle(img, (x - ancho // 3, y - alto * 2 // 5), (x + ancho // 3, y), (90, 60, 40), -1)  # piernas
    roi = img[max(0, y1):y2, max(0, x1):x2]
    lado = max(4, alto // 6)
    h, w = roi.shape[:2]
    chico = cv2.resize(roi, (max(1, w // lado), max(1, h // lado)), interpolation=cv2.INTER_AREA)
    roi[:] = cv2.resize(chico, (w, h), interpolation=cv2.INTER_NEAREST)


def rotulos(img, i):
    # Décima de segundo en grande, en un recuadro oscuro para que se lea sobre cualquier fondo.
    cv2.rectangle(img, (W - 170, 60), (W - 10, 200), (30, 30, 30), -1)
    cv2.putText(img, f".{i}", (W - 160, 175), FUENTE, 4.2, (255, 255, 255), 10, cv2.LINE_AA)
    cv2.putText(img, "decima de segundo", (W - 162, 195), FUENTE, 0.45, (200, 200, 200), 1, cv2.LINE_AA)
    # Barra de avance: un tramo por cuadro.
    for k in range(CUADROS):
        color = (0, 200, 255) if k <= i else (80, 80, 80)
        cv2.rectangle(img, (W - 165 + k * 15, 70), (W - 154 + k * 15, 78), color, -1)
    cv2.rectangle(img, (0, H - 28), (W, H), (25, 25, 25), -1)
    cv2.putText(img, "VIDEO FALSO - sin camara ni personas reales (vision/video_falso.py)", (10, H - 9),
                FUENTE, 0.5, (230, 230, 230), 1, cv2.LINE_AA)


def cuadro(i):
    img = fondo()
    a = i / CUADROS
    # Tres "personas" censuradas que caminan: una cerca por el camino, dos más lejos.
    persona_censurada(img, int(150 + 60 * a), 440, 150)
    persona_censurada(img, int(300 - 30 * a), 285, 60)
    persona_censurada(img, int(70 + 20 * a), 300, 70)
    rotulos(img, i)
    return img


def main():
    SALIDA.mkdir(parents=True, exist_ok=True)
    total = 0
    for i in range(CUADROS):
        ok, buf = cv2.imencode(".jpg", cuadro(i), [cv2.IMWRITE_JPEG_QUALITY, CALIDAD])
        assert ok
        (SALIDA / f"cuadro_{i}.jpg").write_bytes(buf.tobytes())
        total += len(buf)
    print(f"{CUADROS} cuadros de {W}x{H} en {SALIDA} ({total / 1024:.0f} KB en total)")


if __name__ == "__main__":
    main()
