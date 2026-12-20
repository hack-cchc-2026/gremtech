"""Vista de altura precalculada: el clip se analiza UNA vez y después solo se reproduce.

La vista de altura de la demo es un video grabado en bucle. Analizarlo en vivo, cuadro a cuadro, ocupa
la misma tarjeta gráfica y el mismo procesador que la cámara del casco y la deja a ~4 fps. Aquí:

    python altura_precalculada.py generar    --fuente clip.mp4 --zonas zonas.json --modelo area.pt --salida carpeta
    python altura_precalculada.py reproducir --carpeta carpeta --empresa EMP-01 [--camara cam-area]

`generar` corre el mismo detector del modo área, pixela a toda persona con su recuadro completo (fallo
cerrado: si algo falla, no se escribe ningún cuadro sin censura) y guarda los cuadros ya censurados más
el resumen por zona de cada ventana de `area.INTERVALO_S`. `reproducir` no usa modelos ni mira el video
original: sube esos cuadros al backend como `--video-remoto altura` y manda los mismos eventos de área
(`POST /api/eventos`) al ritmo del video, en bucle. El agente de área del backend los lee igual que en vivo.

El video original nunca se sube: solo los cuadros ya censurados.
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from pathlib import Path

FPS_SALIDA = 10  # cuadros por segundo del video precalculado
ANCHO_MAX = 960  # el mismo ancho que viaja con --video-remoto
CALIDAD_ARCHIVO = 92  # se guarda casi sin pérdida: el envío lo vuelve a codificar una sola vez
VERSION = 1


def log(texto: str) -> None:
    print(f"[vision] {texto}", file=sys.stderr, flush=True)


def _ventanas(n_cuadros: int, cuadros_por_ventana: int) -> list[tuple[int, int]]:
    """(inicio, fin) de cada ventana de resumen; un resto muy corto se une a la ventana anterior."""
    corte = list(range(0, n_cuadros, cuadros_por_ventana))
    ventanas = [(i, min(i + cuadros_por_ventana, n_cuadros)) for i in corte]
    if len(ventanas) > 1 and ventanas[-1][1] - ventanas[-1][0] < cuadros_por_ventana // 2:
        inicio, _ = ventanas[-2]
        ventanas = ventanas[:-2] + [(inicio, n_cuadros)]
    return ventanas


def generar(fuente, zonas_ruta, salida, detector, fps_salida: int = FPS_SALIDA, ancho_proceso: int = 1280) -> dict:
    """Analiza `fuente` con `detector` y escribe cuadros censurados y resumen por zona en `salida`."""
    import cv2

    import area
    from video_remoto import reducir

    salida = Path(salida)
    salida.mkdir(parents=True, exist_ok=True)
    cap = cv2.VideoCapture(str(fuente))
    if not cap.isOpened():
        raise SystemExit(f"[vision] no se pudo abrir {fuente}")
    fps_origen = cap.get(cv2.CAP_PROP_FPS) or 30.0
    paso = max(1, round(fps_origen / fps_salida))
    fps_real = fps_origen / paso
    zonas = None
    conteos, n = [], 0
    try:
        indice = 0
        while True:
            ok, cuadro = cap.read()
            if not ok:
                break
            if indice % paso == 0:
                alto, ancho = cuadro.shape[:2]
                if ancho > ancho_proceso:  # se procesa al mismo tamaño que en vivo
                    cuadro = cv2.resize(cuadro, (ancho_proceso, round(alto * ancho_proceso / ancho)),
                                        interpolation=cv2.INTER_AREA)
                    alto, ancho = cuadro.shape[:2]
                if zonas is None:
                    zonas = area.cargar_zonas(zonas_ruta, ancho, alto)
                detecciones = detector.detectar(cuadro)
                conteos.append(area.contar(detecciones, zonas))
                area.pixelar_personas(cuadro, detecciones)  # fallo cerrado: si algo falla antes, no se guarda nada
                ok_jpg, jpg = cv2.imencode(".jpg", reducir(cuadro, ANCHO_MAX), [cv2.IMWRITE_JPEG_QUALITY, CALIDAD_ARCHIVO])
                if not ok_jpg:
                    raise SystemExit("[vision] no se pudo codificar un cuadro")
                (salida / f"{n:05d}.jpg").write_bytes(jpg.tobytes())
                n += 1
            indice += 1
    finally:
        cap.release()
    if not n or zonas is None:
        raise SystemExit("[vision] el video no tiene cuadros")

    por_ventana = max(1, round(area.INTERVALO_S * fps_real))
    eventos = []
    for inicio, fin in _ventanas(n, por_ventana):
        resumen = [area.resumen_zona(z.nombre, [c[z.nombre] for c in conteos[inicio:fin]]) for z in zonas]
        eventos.append({"hasta_cuadro": fin, "zonas": resumen})
    manifiesto = {"version": VERSION, "fps": fps_real, "cuadros": n, "fuente": Path(str(fuente)).name,
                  "zonas": [z.nombre for z in zonas], "eventos": eventos}
    (salida / "manifiesto.json").write_text(json.dumps(manifiesto, ensure_ascii=False, indent=1), encoding="utf-8")
    return manifiesto


def cargar(carpeta) -> tuple[dict, list[bytes]]:
    carpeta = Path(carpeta)
    ruta = carpeta / "manifiesto.json"
    if not ruta.is_file():
        raise SystemExit(f"[vision] {carpeta} no tiene manifiesto.json: primero `generar`")
    manifiesto = json.loads(ruta.read_text(encoding="utf-8"))
    cuadros = [p.read_bytes() for p in sorted(carpeta.glob("*.jpg"))]
    if len(cuadros) != manifiesto["cuadros"] or not cuadros:
        raise SystemExit(f"[vision] {carpeta}: el manifiesto dice {manifiesto['cuadros']} cuadros y hay {len(cuadros)}")
    return manifiesto, cuadros


def reproducir(manifiesto: dict, cuadros: list[bytes], envio, enviador, camara: str | None = None,
               vueltas: int | None = None, reloj=time.monotonic, dormir=time.sleep, decodificar=None) -> int:
    """Sube los cuadros al ritmo del video y manda cada resumen de zona cuando el video llega a su ventana.
    `vueltas=None` repite hasta Ctrl+C. Devuelve cuántos cuadros se publicaron."""
    import area
    import evento

    if decodificar is None:
        import cv2
        import numpy as np

        def decodificar(jpg):
            return cv2.imdecode(np.frombuffer(jpg, np.uint8), cv2.IMREAD_COLOR)

    fps = float(manifiesto["fps"])
    eventos = manifiesto["eventos"]
    publicados = 0
    vuelta = 0
    while vueltas is None or vuelta < vueltas:
        t0 = reloj()
        siguiente = 0
        for i, jpg in enumerate(cuadros):
            espera = t0 + i / fps - reloj()
            if espera > 0:
                dormir(espera)
            if envio.quiere_cuadro():
                if envio.publicar(decodificar(jpg), evento.marca_tiempo()):
                    publicados += 1
            while siguiente < len(eventos) and i + 1 >= eventos[siguiente]["hasta_cuadro"]:
                if enviador is not None:
                    enviador.enviar(area.construir_evento(eventos[siguiente]["zonas"], fps, camara))
                siguiente += 1
        vuelta += 1
    return publicados


def argumentos(argv=None):
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = p.add_subparsers(dest="orden", required=True)
    g = sub.add_parser("generar", help="Analiza el clip una vez y guarda los cuadros censurados y los resúmenes")
    g.add_argument("--fuente", required=True, help="Video (mp4) de la obra vista desde arriba")
    g.add_argument("--zonas", required=True, help="JSON de zonas (como --zonas de main.py)")
    g.add_argument("--modelo", required=True, help="Pesos .pt del modelo de área")
    g.add_argument("--salida", required=True, help="Carpeta de salida (fuera del repositorio)")
    g.add_argument("--imgsz", type=int, default=960)
    g.add_argument("--dispositivo", default="auto")
    r = sub.add_parser("reproducir", help="Sube la vista precalculada en bucle, sin modelos")
    r.add_argument("--carpeta", required=True)
    r.add_argument("--empresa", default=None)
    r.add_argument("--camara", default="cam-area")
    r.add_argument("--vueltas", type=int, default=None, help="Por defecto, en bucle hasta Ctrl+C")
    return p.parse_args(argv)


def main(argv=None) -> int:
    args = argumentos(argv)
    if args.orden == "generar":
        import area
        from detector import Detector

        detector = Detector(args.modelo, imgsz=args.imgsz, dispositivo=args.dispositivo, clases=area.CLASES_AREA, seguir=False)
        log(f"generando con {args.modelo} en {detector.device}, imgsz {args.imgsz}")
        t = time.perf_counter()
        man = generar(args.fuente, args.zonas, args.salida, detector)
        log(f"{man['cuadros']} cuadros a {man['fps']:.1f} fps y {len(man['eventos'])} resúmenes en {args.salida} "
            f"({time.perf_counter() - t:.0f} s)")
        return 0

    import empresa
    from enviador import Enviador
    from video_remoto import EnvioVideo

    if args.empresa:
        empresa.fijar(args.empresa)
    manifiesto, cuadros = cargar(args.carpeta)
    envio = EnvioVideo("altura", fps_max=manifiesto["fps"] * 1.6).iniciar()  # margen: el ritmo lo pone este script
    enviador = Enviador().iniciar()
    log(f"altura precalculada: {len(cuadros)} cuadros a {manifiesto['fps']:.1f} fps de {manifiesto['fuente']}; "
        f"video a {envio.url} y eventos a {enviador.url}")
    try:
        reproducir(manifiesto, cuadros, envio, enviador, args.camara, args.vueltas)
    except KeyboardInterrupt:
        pass
    finally:
        log(f"video: {envio.enviados} cuadros enviados, {envio.fallidos} fallidos")
        envio.detener()
        enviador.detener()
    return 0


if __name__ == "__main__":
    sys.exit(main())
