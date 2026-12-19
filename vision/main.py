"""Agente de terreno: cámara -> YOLO-World + ByteTrack + QR -> evento `observacion`.

Uso:
    python vision/main.py --fuente 0 --mostrar
    python vision/main.py --fuente obra.mp4 --salida eventos.jsonl
"""

from __future__ import annotations

import argparse
import os
import sys
import time

import cv2

import evento
import qr
import reglas
from captura import Captura
from detector import Detector

MODELO_POR_DEFECTO = r"C:\Users\Dacier\Documents\Dev_CChC\raw_gremtech\modelos\yolov8s-worldv2.pt"

COLORES = {"person": (0, 200, 0), "hard hat": (0, 220, 255), "safety vest": (0, 140, 255)}
COLOR_PELIGRO = (0, 0, 255)


def argumentos(argv=None):
    p = argparse.ArgumentParser(description="Agente de terreno Gremtech")
    p.add_argument("--fuente", default="0", help="Índice de webcam (0, 1, ...) o ruta a un video")
    p.add_argument("--modelo", default=os.environ.get("VISION_MODELO", MODELO_POR_DEFECTO))
    p.add_argument("--imgsz", type=int, default=640)
    p.add_argument("--mostrar", action="store_true", help="Ventana con recuadros (q o Esc para salir)")
    p.add_argument("--salida", help="Archivo .jsonl para los eventos; si no se indica, se imprimen")
    return p.parse_args(argv)


def log(msg: str) -> None:
    # A stderr, para que stdout quede solo con eventos JSONL.
    print(f"[vision] {msg}", file=sys.stderr, flush=True)


def dibujar(cuadro, detecciones, personas, zona, fps):
    por_track = {p["track"]: p for p in personas}
    for d in detecciones:
        x1, y1, x2, y2 = map(int, d.caja)
        if d.clase == "person" and d.track in por_track:
            p = por_track[d.track]
            ok = p["casco"] and p["chaleco"]
            color = (0, 200, 0) if ok else (0, 0, 255)
            texto = f"#{d.track} {p['trabajador'] or '?'} casco:{'si' if p['casco'] else 'no'} chaleco:{'si' if p['chaleco'] else 'no'}"
            if p["cerca_de"]:
                texto += " cerca:" + ",".join(p["cerca_de"])
        else:
            color = COLORES.get(d.clase, COLOR_PELIGRO)
            texto = f"{d.clase} {d.conf:.2f}"
        cv2.rectangle(cuadro, (x1, y1), (x2, y2), color, 2)
        cv2.putText(cuadro, texto, (x1, max(15, y1 - 6)), cv2.FONT_HERSHEY_SIMPLEX, 0.5, color, 1, cv2.LINE_AA)
    cv2.putText(cuadro, f"zona {zona or '-'}  {fps:.1f} fps", (10, 28), cv2.FONT_HERSHEY_SIMPLEX, 0.8, (255, 255, 255), 2, cv2.LINE_AA)


def main(argv=None) -> int:
    args = argumentos(argv)
    detector = Detector(args.modelo, imgsz=args.imgsz)
    log(f"modelo {args.modelo} en {detector.device}, imgsz {args.imgsz}")
    captura = Captura(args.fuente)
    log(f"fuente {args.fuente} ({captura.tipo}) a {captura.ancho}x{captura.alto}, {captura.fps_fuente:.0f} fps")

    lector = qr.LectorQR()
    estado = reglas.Estado()
    emisor = evento.Emisor(args.salida)

    fps = 0.0
    cuadros = 0
    t_inicio = t_prev = time.perf_counter()
    try:
        while True:
            cuadro = captura.leer()
            if cuadro is None:
                break

            detecciones = detector.detectar(cuadro)
            personas_det = [d for d in detecciones if d.clase == "person"]
            estado.aplicar_qr(lector.leer(cuadro), personas_det, evento.ahora().hour, qr.clasificar)
            personas, peligros = reglas.evaluar_personas(detecciones, estado)

            t = time.perf_counter()
            instantaneo = 1.0 / max(t - t_prev, 1e-6)
            fps = instantaneo if cuadros == 0 else 0.9 * fps + 0.1 * instantaneo
            t_prev = t
            cuadros += 1

            ev = evento.construir(fuente=captura.tipo, zona=estado.zona, fps=fps, personas=personas, peligros=peligros)
            emisor.quizas_emitir(ev)

            if args.mostrar:
                dibujar(cuadro, detecciones, personas, estado.zona, fps)
                cv2.imshow("Gremtech vision", cuadro)
                if cv2.waitKey(1) & 0xFF in (ord("q"), 27):
                    break
    except KeyboardInterrupt:
        pass
    finally:
        total = time.perf_counter() - t_inicio
        if cuadros:
            log(f"{cuadros} cuadros en {total:.1f} s: {cuadros / total:.1f} fps promedio")
        captura.cerrar()
        emisor.cerrar()
        if args.mostrar:
            cv2.destroyAllWindows()
    return 0


if __name__ == "__main__":
    sys.exit(main())
