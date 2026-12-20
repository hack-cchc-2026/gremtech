"""Trazos que se dibujan sobre el video publicado: esquinas, líneas guía y etiquetas del análisis.

Se dibuja sobre la COPIA ya censurada (personas pixeladas, QR pixelados) y solo con lo que el contrato
ya publica a cualquier espectador: "Sin casco", "Cerca de escalera", "Aglomeración". Nunca el número de
seguimiento, el código del trabajador, el texto de un QR ni el rol: la etiqueta de una persona liberada
es igual a la de una censurada.

Dos escenas:
- `dibujar_terreno`: cámara del casco, en vivo. Recuadros de personas con su EPP, objetos peligrosos
  (se recuerdan `MemoriaPeligros.VIGENCIA_S` segundos) y una línea guía de la persona al peligro.
- `dibujar_area`: vista de arriba precalculada. Polígonos de zona que se tiñen según lo que concluye el
  agente de área, un barrido cuando una zona pasa a pedir inspección y una llamada con la razón.
"""

from __future__ import annotations

import math
from functools import lru_cache

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

import reglas

# Colores RGB
OK = (52, 211, 153)
ATENCION = (251, 191, 36)
ALERTA = (248, 113, 113)
NEUTRO = (226, 232, 240)
INFO = (56, 189, 248)
NIVEL_COLOR = {"ok": OK, "atencion": ATENCION, "alerta": ALERTA}

AGLOMERACION = 5  # igual que PERSONAS_AGLOMERACION en AgenteAreaService (backend)
NOMBRE_PELIGRO = {"escalera": "Escalera", "silla": "Silla", "material_desordenado": "Material desordenado"}
NOMBRE_MAQUINA = {"forklift": "Montacargas", "excavator": "Excavadora", "truck": "Camión", "crane": "Grúa"}


def _bgr(c):
    return c[2], c[1], c[0]


@lru_cache(maxsize=16)
def _fuente(px: int, negrita: bool):
    nombres = ("segoeuib.ttf", "arialbd.ttf", "DejaVuSans-Bold.ttf") if negrita else ("segoeui.ttf", "arial.ttf", "DejaVuSans.ttf")
    for nombre in nombres:
        try:
            return ImageFont.truetype(nombre, px)
        except OSError:
            continue
    return ImageFont.load_default()


@lru_cache(maxsize=512)
def _parche(lineas: tuple, color: tuple, px: int) -> np.ndarray:
    """Etiqueta RGBA: fondo oscuro translúcido, borde de color y texto. Se dibuja una vez por texto."""
    titulo, sub = lineas
    f1, f2 = _fuente(px, True), _fuente(max(9, round(px * 0.85)), False)
    tmp = ImageDraw.Draw(Image.new("RGBA", (1, 1)))
    b1 = tmp.textbbox((0, 0), titulo, font=f1)
    b2 = tmp.textbbox((0, 0), sub, font=f2) if sub else (0, 0, 0, 0)
    pad = round(px * 0.55)
    punto = round(px * 0.5)
    ancho = pad + punto + round(px * 0.4) + max(b1[2], b2[2]) + pad
    alto = pad + (b1[3] - b1[1]) + (round(px * 0.3) + (b2[3] - b2[1]) if sub else 0) + pad
    img = Image.new("RGBA", (ancho, alto), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, ancho - 1, alto - 1], radius=round(px * 0.55), fill=(10, 18, 32, 218), outline=color + (255,), width=1)
    d.ellipse([pad, pad + (b1[3] - b1[1] - punto) // 2 + 1, pad + punto, pad + (b1[3] - b1[1] - punto) // 2 + 1 + punto], fill=color + (255,))
    x = pad + punto + round(px * 0.4)
    d.text((x, pad - b1[1]), titulo, font=f1, fill=(255, 255, 255, 255))
    if sub:
        d.text((x, pad + (b1[3] - b1[1]) + round(px * 0.3) - b2[1]), sub, font=f2, fill=(203, 213, 225, 255))
    return np.array(img)


def _pegar(frame, parche, x: int, y: int, vis: float = 1.0) -> None:
    ph, pw = parche.shape[:2]
    alto, ancho = frame.shape[:2]
    x0, y0, x1, y1 = max(x, 0), max(y, 0), min(x + pw, ancho), min(y + ph, alto)
    if x1 <= x0 or y1 <= y0:
        return
    p = parche[y0 - y:y1 - y, x0 - x:x1 - x]
    a = p[..., 3:4].astype(np.float32) / 255.0 * vis
    roi = frame[y0:y1, x0:x1]
    roi[:] = (roi.astype(np.float32) * (1 - a) + p[..., 2::-1].astype(np.float32) * a).astype(np.uint8)


class Colocador:
    """Pone etiquetas sin que se tapen entre sí ni salgan del cuadro."""

    def __init__(self, ancho: int, alto: int):
        self.ancho, self.alto, self.rects = ancho, alto, []

    def poner(self, frame, x: float, y: float, titulo: str, sub: str | None, color, px: int, vis: float = 1.0):
        parche = _parche((titulo, sub), tuple(color), px)
        ph, pw = parche.shape[:2]
        x = int(min(max(4, x), max(4, self.ancho - pw - 4)))
        y = int(min(max(4, y), max(4, self.alto - ph - 4)))
        for _ in range(8):
            choque = next((r for r in self.rects if not (x + pw <= r[0] or r[0] + r[2] <= x or y + ph <= r[1] or r[1] + r[3] <= y)), None)
            if choque is None:
                break
            y = choque[1] + choque[3] + 3
            if y + ph > self.alto - 4:
                y = max(4, choque[1] - ph - 3)
        self.rects.append((x, y, pw, ph))
        _pegar(frame, parche, x, y, vis)
        return x, y, pw, ph


def tinte(frame, caja, color, a: float) -> None:
    x1, y1, x2, y2 = (int(v) for v in caja)
    h, w = frame.shape[:2]
    x1, y1, x2, y2 = max(0, x1), max(0, y1), min(w, x2), min(h, y2)
    if x2 > x1 and y2 > y1:
        roi = frame[y1:y2, x1:x2]
        cv2.addWeighted(roi, 1 - a, np.full_like(roi, _bgr(color)), a, 0, dst=roi)  # enteros de 8 bits: rápido


def esquinas(frame, caja, color, grosor: int, fraccion: float = 0.28) -> None:
    """Cuatro esquinas en L y un borde fino: se ve el objeto sin tapar lo de adentro."""
    x1, y1, x2, y2 = (int(v) for v in caja)
    largo = max(6, int(min(x2 - x1, y2 - y1) * fraccion))
    c = _bgr(color)
    cv2.rectangle(frame, (x1, y1), (x2, y2), c, 1, cv2.LINE_AA)
    for (x, y, dx, dy) in ((x1, y1, 1, 1), (x2, y1, -1, 1), (x1, y2, 1, -1), (x2, y2, -1, -1)):
        cv2.line(frame, (x, y), (x + dx * largo, y), c, grosor, cv2.LINE_AA)
        cv2.line(frame, (x, y), (x, y + dy * largo), c, grosor, cv2.LINE_AA)


def guia(frame, a, b, color, grosor: int) -> None:
    """Línea punteada de `a` a `b` con un punto en `b`: 'esto señala aquello'."""
    ax, ay = a
    bx, by = b
    largo = math.hypot(bx - ax, by - ay)
    if largo < 2:
        return
    paso = max(6, grosor * 5)
    c = _bgr(color)
    for ancho, tinta in ((grosor + 2, (20, 20, 20)), (grosor, c)):  # borde oscuro debajo: se lee sobre cualquier fondo
        for k in range(0, int(largo), paso * 2):
            t0, t1 = k / largo, min(k + paso, largo) / largo
            cv2.line(frame, (int(ax + (bx - ax) * t0), int(ay + (by - ay) * t0)),
                     (int(ax + (bx - ax) * t1), int(ay + (by - ay) * t1)), tinta, ancho, cv2.LINE_AA)
    cv2.circle(frame, (int(bx), int(by)), grosor + 4, (20, 20, 20), -1, cv2.LINE_AA)
    cv2.circle(frame, (int(bx), int(by)), grosor + 2, c, -1, cv2.LINE_AA)


def _centro(caja):
    return (caja[0] + caja[2]) / 2, (caja[1] + caja[3]) / 2


# --- cámara del casco ---

def etiqueta_persona(p: dict | None) -> tuple[str, tuple]:
    """(texto, color) de una persona. Solo EPP: no usa track, trabajador, rol ni consentimiento."""
    if p is None:
        return "Persona", NEUTRO
    falta = [prenda for prenda, clave in (("casco", "casco"), ("chaleco", "chaleco")) if p.get(clave) is False]
    if falta:
        return "Sin " + " ni ".join(falta), ALERTA
    if p.get("casco") and p.get("chaleco"):
        return "EPP completo", OK
    return "Persona", NEUTRO


class MemoriaPeligros:
    """Un objeto peligroso sigue marcado unos segundos aunque el detector falle en un cuadro."""

    VIGENCIA_S = 2.0

    def __init__(self):
        self._vistos: list[list] = []  # [codigo, caja, t]

    def actualizar(self, objetos, t: float) -> list[tuple]:
        """`objetos`: [(codigo, caja)] de este cuadro. Devuelve [(codigo, caja, edad_s)] vigentes."""
        for codigo, caja in objetos:
            cx, cy = _centro(caja)
            ancho = max(1.0, caja[2] - caja[0])
            previo = next((v for v in self._vistos if v[0] == codigo and abs(_centro(v[1])[0] - cx) < ancho
                           and abs(_centro(v[1])[1] - cy) < ancho), None)
            if previo is None:
                self._vistos.append([codigo, caja, t])
            else:
                previo[1], previo[2] = caja, t
        self._vistos = [v for v in self._vistos if t - v[2] <= self.VIGENCIA_S]
        return [(v[0], v[1], t - v[2]) for v in self._vistos]


def dibujar_terreno(frame, detecciones, personas: list[dict], memoria: MemoriaPeligros, t: float) -> None:
    """Dibuja en `frame` (copia ya censurada) lo que el análisis ve ahora."""
    alto, ancho = frame.shape[:2]
    u = ancho / 960.0
    px, g = max(11, round(13 * u)), max(1, round(2 * u))
    por_track = {p["track"]: p for p in personas}
    peligros = memoria.actualizar(reglas.objetos_peligrosos(detecciones), t)
    colocador = Colocador(ancho, alto)
    colocador.rects.append((0, 0, 0, 0))

    for d in detecciones:  # prendas: solo un borde fino, sin texto
        if d.clase in ("hard hat", "safety vest"):
            x1, y1, x2, y2 = (int(v) for v in d.caja)
            cv2.rectangle(frame, (x1, y1), (x2, y2), _bgr(INFO), 1, cv2.LINE_AA)

    for codigo, caja, edad in peligros:  # objetos peligrosos
        tinte(frame, caja, ALERTA, 0.16)
        esquinas(frame, caja, ALERTA, g if edad < 1.2 else 1)

    objetivo = {}
    for d in detecciones:
        if d.clase != "person":
            continue
        texto, color = etiqueta_persona(por_track.get(d.track))
        tinte(frame, d.caja, color, 0.10)
        esquinas(frame, d.caja, color, g)
        objetivo[d.track] = (d, texto, color)

    for track, (d, texto, color) in objetivo.items():
        p = por_track.get(track) or {}
        cerca = [c for c in p.get("cerca_de", []) if c in NOMBRE_PELIGRO]
        sub = "Cerca de " + ", ".join(NOMBRE_PELIGRO[c].lower() for c in cerca) if cerca else None
        for codigo, caja, edad in peligros:  # línea guía de la persona al peligro cercano
            if codigo in cerca:
                guia(frame, _centro(d.caja), _centro(caja), ALERTA, g)
        colocador.poner(frame, d.caja[0], d.caja[1] - round(px * 2.3) - (round(px * 1.2) if sub else 0), texto, sub, color, px)

    for codigo, caja, edad in peligros:
        if edad < 1.2:
            colocador.poner(frame, caja[0], caja[3] + 4, "Peligro: " + NOMBRE_PELIGRO.get(codigo, codigo).lower(), None, ALERTA, px)
    colocador.poner(frame, 8 * u, 8 * u, "Detección en vivo", None, INFO, px)


# --- vista de arriba (precalculada) ---

def motivos_zona(r: dict) -> tuple[str, list[str], str]:
    """(nivel, razones, accion) de una zona, con la misma regla que `AgenteAreaService.motivo`."""
    personas = r.get("personas") or 0
    razones, nivel = [], "ok"
    if personas >= AGLOMERACION:
        razones.append("Aglomeración")
        nivel = "alerta"
    if personas > 0 and r.get("detalle_suficiente") is False:
        razones.append("Sin detalle de EPP")
        nivel = nivel if nivel == "alerta" else "atencion"
    if personas > 0 and r.get("maquinaria"):
        razones.append("Maquinaria cerca")
        nivel = "alerta"
    return nivel, razones, "pide inspección"


class EscenaArea:
    """Datos fijos de la vista precalculada: polígonos de zona, ventanas de resumen y su estado."""

    def __init__(self, poligonos: dict[str, list], tam: tuple[int, int], ventanas: list[tuple[int, int, list[dict]]], fps: float):
        self.ancho, self.alto = tam
        self.fps = fps
        self.poligonos = {n: np.asarray(p, np.int32).reshape(-1, 1, 2) for n, p in poligonos.items()}
        self.ventanas = []
        for ini, fin, resumen in ventanas:
            estado = {r["zona"]: (*motivos_zona(r), r) for r in resumen}
            self.ventanas.append((ini, fin, estado))
        self.mascaras = {}
        for n, pts in self.poligonos.items():
            m = np.zeros((self.alto, self.ancho), np.uint8)
            cv2.fillPoly(m, [pts], 255)
            self.mascaras[n] = m

    def ventana(self, i: int) -> int:
        for k, (ini, fin, _) in enumerate(self.ventanas):
            if i < fin:
                return k
        return len(self.ventanas) - 1

    def zona_de(self, punto) -> str | None:
        for n, pts in self.poligonos.items():
            if cv2.pointPolygonTest(pts, (float(punto[0]), float(punto[1])), False) >= 0:
                return n
        return None


def dibujar_area(frame, i: int, escena: EscenaArea, detecciones: list) -> None:
    """`detecciones`: [(clase, caja)] de este cuadro, ya a la escala del cuadro."""
    alto, ancho = frame.shape[:2]
    u = ancho / 960.0
    px, g = max(11, round(13 * u)), max(1, round(2 * u))
    k = escena.ventana(i)
    ini, fin, estado = escena.ventanas[k]
    previo = escena.ventanas[(k - 1) % len(escena.ventanas)][2]
    siguiente = escena.ventanas[(k + 1) % len(escena.ventanas)][2]
    t_rel, dur, t_abs = (i - ini) / escena.fps, (fin - ini) / escena.fps, i / escena.fps
    pulso = 0.85 + 0.15 * math.sin(2 * math.pi * 0.8 * t_abs)

    for nombre, pts in escena.poligonos.items():  # zonas teñidas por lo que concluye el agente
        nivel = estado[nombre][0] if nombre in estado else "ok"
        color = NIVEL_COLOR[nivel]
        a = {"ok": 0.06, "atencion": 0.14, "alerta": 0.22}[nivel] * pulso
        capa = frame.copy()
        cv2.fillPoly(capa, [pts], _bgr(color))
        cv2.addWeighted(capa, a, frame, 1 - a, 0, dst=frame)
        cv2.polylines(frame, [pts], True, _bgr(color), 1 if nivel == "ok" else g, cv2.LINE_AA)
        antes = previo[nombre][0] if nombre in previo else "ok"
        if nivel != "ok" and antes == "ok" and t_rel < 0.8:  # barrido: el agente 'mira' la zona
            x, y, w, h = cv2.boundingRect(pts)
            yy = int(y + h * (t_rel / 0.8))
            banda = np.zeros_like(escena.mascaras[nombre])
            banda[max(0, yy - g * 2):yy + g * 2, :] = 255
            m = cv2.bitwise_and(escena.mascaras[nombre], banda) > 0
            frame[m] = (frame[m].astype(np.float32) * 0.35 + np.array(_bgr(NEUTRO), np.float32) * 0.65).astype(np.uint8)

    colocador = Colocador(ancho, alto)
    dentro: dict[str, list] = {n: [] for n in escena.poligonos}
    for clase, caja in detecciones:
        pie = ((caja[0] + caja[2]) / 2, caja[3])
        zona = escena.zona_de(pie)
        if clase == "person":
            color = NIVEL_COLOR[estado[zona][0]] if zona in estado else NEUTRO
            tinte(frame, caja, color, 0.12)
            esquinas(frame, caja, color, max(1, g - 1))
            if zona:
                dentro[zona].append(_centro(caja))
        elif clase in NOMBRE_MAQUINA:
            esquinas(frame, caja, ATENCION, g)
            colocador.poner(frame, caja[0], caja[1] - round(px * 1.9), NOMBRE_MAQUINA[clase], None, ATENCION, px)

    for nombre, pts in escena.poligonos.items():
        nivel, razones, accion, r = estado[nombre] if nombre in estado else ("ok", [], "", {"personas": 0})
        personas = r.get("personas") or 0
        sig_nivel = siguiente[nombre][0] if nombre in siguiente else "ok"
        ant_nivel = previo[nombre][0] if nombre in previo else "ok"
        vis = 1.0
        if ant_nivel == "ok" and t_rel < 0.35:
            vis = t_rel / 0.35
        if sig_nivel == "ok" and dur - t_rel < 0.45:
            vis = min(vis, max(0.0, (dur - t_rel) / 0.45))
        cima = pts.reshape(-1, 2)[pts.reshape(-1, 2)[:, 1].argmin()]
        if nivel == "ok" or not razones:
            etiqueta = f"{nombre} · {personas} persona{'s' if personas != 1 else ''}" if personas else f"{nombre} · libre"
            colocador.poner(frame, cima[0] + 6 * u, cima[1] + 6 * u, etiqueta, None, NEUTRO if not personas else OK, px)
            continue
        centros = dentro[nombre]
        meta = (float(np.mean([c[0] for c in centros])), float(np.mean([c[1] for c in centros]))) if centros \
            else tuple(float(v) for v in pts.reshape(-1, 2).mean(axis=0))
        color = NIVEL_COLOR[nivel]
        titulo = f"{nombre} · {personas} persona{'s' if personas != 1 else ''}"
        sub = " · ".join(razones) + "  →  " + accion
        x, y, pw, ph = colocador.poner(frame, cima[0], cima[1] - round(px * 3.4), titulo, sub, color, px, vis)
        if vis > 0.5:
            guia(frame, (x + round(px * 1.2), y + ph), meta, color, g)
    colocador.poner(frame, 8 * u, 8 * u, "Agente de área · analizando", "video grabado · personas pixeladas", INFO, px)
