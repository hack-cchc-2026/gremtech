"""Modo área (contrato v1.4, sección 1c): una cámara alta cuenta por zona, sin identificar a nadie.

    python vision/main.py --modo area --fuente obra.mp4 --zonas zonas.json
    python vision/main.py --modo area --fuente obra.mp4 --zonas zonas.json --marcar-zonas

Cada zona es un polígono en píxeles del cuadro procesado (el que sale de `Captura`, hasta 1280 de
ancho). Una persona, máquina u objeto cuenta en la zona donde cae el pie de su recuadro (centro del
borde inferior). Cada 2 s sale un evento `tipo: "area"` con exactamente las claves de
docs/ejemplos/area.json. No se leen QR, no se usan tracks y nada identifica a una persona.
"""

from __future__ import annotations

import json
import math
import statistics
import string
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path

import cv2
import numpy as np

import censura
import evento
import qr
import reglas

ALTURA_MIN_PX = 40  # criterio: con una mediana menor no se puede juzgar el EPP (contrato v1.4, 1c)
INTERVALO_S = 2.0
FUENTE = "area"
# Clase de YOLO-World -> tipo de maquinaria del contrato, en el orden en que salen en el evento.
MAQUINARIA = {"forklift": "montacargas", "excavator": "excavadora", "truck": "camion", "crane": "grua"}
CLASES_AREA = ["person", *reglas.OBJETO_A_CODIGO, *sorted(reglas.MATERIALES), *MAQUINARIA]

COLOR_ZONA = (255, 200, 0)
COLOR_PERSONA = (0, 0, 255)
COLOR_OBJETO = (0, 140, 255)


@dataclass(frozen=True)
class Zona:
    nombre: str
    puntos: tuple[tuple[float, float], ...]

    def contiene(self, punto) -> bool:
        poligono = np.asarray(self.puntos, np.float32).reshape(-1, 1, 2)
        return cv2.pointPolygonTest(poligono, (float(punto[0]), float(punto[1])), False) >= 0


# --- configuración de zonas ---

def _nombre_valido(nombre) -> bool:
    return isinstance(nombre, str) and qr.ZONA.match(f"ZONA:{nombre}") is not None


def zonas_desde_datos(datos, ancho: int | None = None, alto: int | None = None) -> list[Zona]:
    """Acepta una lista de {zona, puntos} o {"ancho", "alto", "zonas": [...]}.

    Si el archivo dice para qué tamaño de cuadro se marcó y el cuadro procesado es otro, los
    puntos se escalan. ValueError con el detalle si algo no sirve.
    """
    escala = (1.0, 1.0)
    if isinstance(datos, dict):
        if ancho and alto and datos.get("ancho") and datos.get("alto"):
            escala = (ancho / float(datos["ancho"]), alto / float(datos["alto"]))
        datos = datos.get("zonas")
    if not isinstance(datos, list) or not datos:
        raise ValueError("se espera una lista no vacía de {zona, puntos} (o {\"zonas\": [...]})")
    zonas, vistos = [], set()
    for i, z in enumerate(datos):
        if not isinstance(z, dict):
            raise ValueError(f"zonas[{i}]: debe ser un objeto {{zona, puntos}}")
        nombre, puntos = z.get("zona"), z.get("puntos")
        if not _nombre_valido(nombre):
            raise ValueError(f"zonas[{i}].zona: {nombre!r} no vale; usa el formato Z-A")
        if nombre in vistos:
            raise ValueError(f"zonas[{i}].zona: {nombre} está repetida")
        vistos.add(nombre)
        if not isinstance(puntos, list) or len(puntos) < 3:
            raise ValueError(f"{nombre}: el polígono necesita 3 puntos o más")
        limpios = []
        for p in puntos:
            if (not isinstance(p, (list, tuple)) or len(p) != 2
                    or not all(isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v) for v in p)):
                raise ValueError(f"{nombre}: cada punto es [x, y] en píxeles, no {p!r}")
            limpios.append((p[0] * escala[0], p[1] * escala[1]))
        zonas.append(Zona(nombre, tuple(limpios)))
    return zonas


def cargar_zonas(ruta, ancho: int | None = None, alto: int | None = None) -> list[Zona]:
    try:
        datos = json.loads(Path(ruta).read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        raise ValueError(f"no pude leer {ruta}: {e}") from e
    try:
        return zonas_desde_datos(datos, ancho, alto)
    except ValueError as e:
        raise ValueError(f"{ruta}: {e}") from e


def guardar_zonas(ruta, zonas: list[Zona], ancho: int, alto: int) -> None:
    """Un polígono por línea, para que se pueda corregir a mano (como zonas_ejemplo.json)."""
    lineas = [
        "    " + json.dumps({"zona": z.nombre, "puntos": [[int(round(x)), int(round(y))] for x, y in z.puntos]},
                            ensure_ascii=False)
        for z in zonas
    ]
    texto = f'{{\n  "ancho": {int(ancho)},\n  "alto": {int(alto)},\n  "zonas": [\n' + ",\n".join(lineas) + "\n  ]\n}\n"
    Path(ruta).write_text(texto, encoding="utf-8")


# --- conteo ---

def pie(caja) -> tuple[float, float]:
    """Centro del borde inferior: donde la persona o la máquina toca el suelo."""
    return (caja[0] + caja[2]) / 2, caja[3]


@dataclass
class ConteoZona:
    personas: int = 0
    maquinaria: Counter = field(default_factory=Counter)
    peligros: set = field(default_factory=set)
    alturas: list = field(default_factory=list)  # alto en px del recuadro de cada persona


def contar(detecciones, zonas: list[Zona]) -> dict[str, ConteoZona]:
    """Conteo de un cuadro por zona. Si dos polígonos se tocan, lo que cae en ambos cuenta en los dos."""
    conteo = {}
    for z in zonas:
        dentro = [d for d in detecciones if z.contiene(pie(d.caja))]
        personas = [d for d in dentro if d.clase == "person"]
        conteo[z.nombre] = ConteoZona(
            personas=len(personas),
            maquinaria=Counter(MAQUINARIA[d.clase] for d in dentro if d.clase in MAQUINARIA),
            # Mismos códigos y misma regla que el modo terreno: 3 o más materiales en la zona.
            peligros={codigo for codigo, _ in reglas.objetos_peligrosos(dentro)},
            alturas=[d.caja[3] - d.caja[1] for d in personas],
        )
    return conteo


def detalle_suficiente(altura_px) -> bool | None:
    """False si la mediana de altura es menor que ALTURA_MIN_PX; None si no hay personas que medir."""
    return None if altura_px is None else altura_px >= ALTURA_MIN_PX


def resumen_zona(nombre: str, cuadros: list[ConteoZona]) -> dict:
    """Une los cuadros de un intervalo: mediana baja de los conteos (un cuadro suelto no cuenta),
    peligros vistos en al menos la mitad de los cuadros y mediana de todas las alturas."""
    personas = statistics.median_low([c.personas for c in cuadros]) if cuadros else 0
    maquinaria = {}
    for tipo in MAQUINARIA.values():
        n = statistics.median_low([c.maquinaria.get(tipo, 0) for c in cuadros]) if cuadros else 0
        if n:
            maquinaria[tipo] = n
    vistos = Counter(codigo for c in cuadros for codigo in c.peligros)
    peligros = sorted(codigo for codigo, n in vistos.items() if 2 * n >= len(cuadros))
    alturas = [a for c in cuadros for a in c.alturas]
    altura = int(round(statistics.median(alturas))) if alturas and personas else None
    return {
        "zona": nombre,
        "personas": personas,
        "maquinaria": maquinaria,
        "peligros": peligros,
        "altura_persona_px": altura,
        "detalle_suficiente": detalle_suficiente(altura),
    }


class Acumulador:
    """Junta el conteo de cada cuadro y cada INTERVALO_S entrega el resumen de todas las zonas."""

    def __init__(self, zonas: list[Zona], intervalo_s: float = INTERVALO_S):
        self.zonas = zonas
        self.intervalo_s = intervalo_s
        self._cuadros: list[dict[str, ConteoZona]] = []
        self._inicio: float | None = None

    def agregar(self, conteo: dict[str, ConteoZona], t: float) -> None:
        if self._inicio is None:
            self._inicio = t
        self._cuadros.append(conteo)

    def listo(self, t: float) -> bool:
        return self._inicio is not None and t - self._inicio >= self.intervalo_s

    def resumir(self) -> list[dict]:
        zonas = [resumen_zona(z.nombre, [c[z.nombre] for c in self._cuadros]) for z in self.zonas]
        self._cuadros, self._inicio = [], None
        return zonas


def construir_evento(zonas: list[dict], fps: float, camara: str | None = None, ts: str | None = None) -> dict:
    """Mismo orden y claves que area.json."""
    return {
        "tipo": "area",
        "ts": ts or evento.marca_tiempo(),
        "camara": camara or evento.CAMARA,
        "fuente": FUENTE,
        "fps": round(fps, 1),
        "zonas": zonas,
    }


# --- privacidad e imagen ---

def pixelar_personas(cuadro, detecciones) -> int:
    """Fallo cerrado: toda persona se pixela con su recuadro completo y margen, sin excepciones."""
    cajas = [censura.con_margen(d.caja, censura.MARGEN) for d in detecciones if d.clase == "person"]
    censura.pixelar(cuadro, cajas)
    return len(cajas)


def procesar(detector, zonas: list[Zona], cuadro, censurar: bool, servidor=None, ts: str | None = None):
    """(detecciones, conteo). Con `censurar` (--mostrar o --video-puerto) se pixela antes de publicar o
    mostrar; al video va una copia sin dibujos."""
    detecciones = detector.detectar(cuadro)
    if censurar or servidor is not None:
        pixelar_personas(cuadro, detecciones)
    if servidor is not None and servidor.quiere_cuadro():
        servidor.publicar(cuadro.copy(), ts)
    return detecciones, contar(detecciones, zonas)


def dibujar(cuadro, detecciones, zonas: list[Zona], resumen: list[dict] | None, fps: float) -> None:
    """Solo para --mostrar, después de pixelar: polígonos, recuadros sin identificación y el último resumen."""
    por_zona = {r["zona"]: r for r in resumen or []}
    for z in zonas:
        pts = np.asarray(z.puntos, np.int32).reshape(-1, 1, 2)
        cv2.polylines(cuadro, [pts], True, COLOR_ZONA, 2)
        r = por_zona.get(z.nombre)
        texto = z.nombre if r is None else f"{z.nombre}: {r['personas']} pers." + (
            "" if r["detalle_suficiente"] is not False else " poco detalle")
        x, y = (int(v) for v in z.puntos[0])
        cv2.putText(cuadro, texto, (x + 4, y + 20), cv2.FONT_HERSHEY_SIMPLEX, 0.6, (0, 0, 0), 4, cv2.LINE_AA)
        cv2.putText(cuadro, texto, (x + 4, y + 20), cv2.FONT_HERSHEY_SIMPLEX, 0.6, COLOR_ZONA, 2, cv2.LINE_AA)
    for d in detecciones:
        x1, y1, x2, y2 = (int(v) for v in d.caja)
        persona = d.clase == "person"
        color = COLOR_PERSONA if persona else COLOR_OBJETO
        cv2.rectangle(cuadro, (x1, y1), (x2, y2), color, 1)
        if not persona:
            etiqueta = MAQUINARIA.get(d.clase) or reglas.OBJETO_A_CODIGO.get(d.clase) or d.clase
            cv2.putText(cuadro, etiqueta, (x1, max(12, y1 - 4)), cv2.FONT_HERSHEY_SIMPLEX, 0.45, color, 1, cv2.LINE_AA)
    cv2.putText(cuadro, f"modo area  {fps:.1f} fps", (10, 24), cv2.FONT_HERSHEY_SIMPLEX, 0.7, (0, 0, 0), 4, cv2.LINE_AA)
    cv2.putText(cuadro, f"modo area  {fps:.1f} fps", (10, 24), cv2.FONT_HERSHEY_SIMPLEX, 0.7, (255, 255, 255), 2, cv2.LINE_AA)


# --- --marcar-zonas ---

class Marcador:
    """Estado de la herramienta de marcar zonas, sin ventana (las pruebas lo usan directo).

    Clic izquierdo: punto. Clic derecho o Retroceso: quita el último punto (o reabre la última zona).
    Enter: cierra el polígono como la siguiente zona libre (Z-A, Z-B, ...). Una letra o un dígito:
    lo cierra como Z-<esa letra>. Esc: cierra lo que haya (3 puntos o más) y termina.
    """

    def __init__(self):
        self.zonas: list[Zona] = []
        self.puntos: list[tuple[int, int]] = []
        self.aviso = ""

    def clic(self, x, y) -> None:
        self.puntos.append((int(x), int(y)))

    def deshacer(self) -> None:
        if self.puntos:
            self.puntos.pop()
        elif self.zonas:
            self.puntos = [tuple(map(int, p)) for p in self.zonas.pop().puntos]

    def siguiente_nombre(self) -> str:
        usados = {z.nombre for z in self.zonas}
        return next((f"Z-{c}" for c in string.ascii_uppercase + string.digits if f"Z-{c}" not in usados), "Z-X")

    def cerrar(self, nombre: str | None = None) -> Zona | None:
        if len(self.puntos) < 3:
            self.aviso = "faltan puntos: un polígono necesita 3 o más"
            return None
        nombre = nombre or self.siguiente_nombre()
        if any(z.nombre == nombre for z in self.zonas):
            self.aviso = f"{nombre} ya existe"
            return None
        zona = Zona(nombre, tuple(self.puntos))
        self.zonas.append(zona)
        self.puntos, self.aviso = [], f"{nombre} guardada"
        return zona

    def tecla(self, k: int) -> bool:
        """Aplica una tecla; True cuando hay que terminar."""
        if k == 27:  # Esc
            if len(self.puntos) >= 3:
                self.cerrar()
            return True
        if k in (10, 13):
            self.cerrar()
        elif k == 8:
            self.deshacer()
        elif 0 <= k < 128 and chr(k).isalnum() and self.puntos:
            self.cerrar(f"Z-{chr(k).upper()}")
        return False

    def dibujar(self, cuadro):
        for z in self.zonas:
            pts = np.asarray(z.puntos, np.int32).reshape(-1, 1, 2)
            cv2.polylines(cuadro, [pts], True, COLOR_ZONA, 2)
            x, y = z.puntos[0]
            cv2.putText(cuadro, z.nombre, (int(x) + 4, int(y) + 20), cv2.FONT_HERSHEY_SIMPLEX, 0.7, COLOR_ZONA, 2, cv2.LINE_AA)
        if self.puntos:
            pts = np.asarray(self.puntos, np.int32).reshape(-1, 1, 2)
            cv2.polylines(cuadro, [pts], False, (0, 255, 0), 2)
            for p in self.puntos:
                cv2.circle(cuadro, p, 4, (0, 255, 0), -1)
        lineas = ["clic: punto | der./Retroceso: deshacer | Enter: cerrar como " + self.siguiente_nombre()
                  + " | letra: Z-<letra> | Esc: guardar y salir", self.aviso]
        for i, linea in enumerate(l for l in lineas if l):
            cv2.putText(cuadro, linea, (10, 24 + 26 * i), cv2.FONT_HERSHEY_SIMPLEX, 0.55, (0, 0, 0), 4, cv2.LINE_AA)
            cv2.putText(cuadro, linea, (10, 24 + 26 * i), cv2.FONT_HERSHEY_SIMPLEX, 0.55, (255, 255, 255), 1, cv2.LINE_AA)
        return cuadro


def marcar_zonas(cuadro, ventana: str = "Gremtech: marcar zonas") -> list[Zona] | None:
    """Abre `cuadro` (ya con las personas pixeladas) para marcar polígonos. None si se cierra la ventana."""
    m = Marcador()

    def raton(evento_cv, x, y, *_):
        if evento_cv == cv2.EVENT_LBUTTONDOWN:
            m.clic(x, y)
        elif evento_cv == cv2.EVENT_RBUTTONDOWN:
            m.deshacer()

    cv2.namedWindow(ventana, cv2.WINDOW_AUTOSIZE)
    cv2.setMouseCallback(ventana, raton)
    try:
        while True:
            cv2.imshow(ventana, m.dibujar(cuadro.copy()))
            k = cv2.waitKey(30)
            if k != -1 and m.tecla(k & 0xFF):
                return m.zonas
            if cv2.getWindowProperty(ventana, cv2.WND_PROP_VISIBLE) < 1:
                return None  # cerró la ventana: no se guarda
    finally:
        cv2.destroyWindow(ventana)
