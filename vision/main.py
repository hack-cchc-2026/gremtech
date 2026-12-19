"""Agente de terreno: cámara -> YOLO-World + ByteTrack + QR -> censura -> evento `observacion`.

Uso:
    $env:VISION_MODELO = "C:\\ruta\\a\\yolov8s-worldv2.pt"
    $env:VISION_MODELO_SEG = "C:\\ruta\\a\\yolo11n-seg.pt"
    python vision/main.py --fuente 0 --mostrar
    python vision/main.py --fuente obra.mp4 --modelo C:\\ruta\\modelo.pt --salida eventos.jsonl
"""

from __future__ import annotations

import argparse
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor

import cv2

import censura
import evento
import qr
import reglas
from captura import Captura, parsear_resolucion
from consentimientos import Consentimientos
from detector import Detector
from enviador import Enviador
from metricas import Metricas, medir
from qr_cliente import EscuchaConsentimientosWS

COLOR_QR = (0, 255, 255)  # amarillo

COLORES = {"person": (0, 200, 0), "hard hat": (0, 220, 255), "safety vest": (0, 140, 255)}
COLOR_PELIGRO = (0, 0, 255)


def argumentos(argv=None):
    p = argparse.ArgumentParser(description="Agente de terreno Gremtech")
    p.add_argument("--fuente", default="0", help="Índice de webcam (0, 1, ...) o ruta a un video")
    p.add_argument("--modelo", default=os.environ.get("VISION_MODELO"), help="Pesos .pt de YOLO-World (o VISION_MODELO)")
    p.add_argument("--resolucion", default="1440x1080",
                   help="Resolución pedida a la webcam (ANCHOxALTO); lo que pase de 1280 de ancho se reduce para procesar")
    p.add_argument("--imgsz", type=int, default=640)
    p.add_argument("--mostrar", action="store_true", help="Ventana con recuadros (q o Esc para salir)")
    p.add_argument("--salida", help="Archivo .jsonl para los eventos; si no se indica, se imprimen")
    p.add_argument("--censura", choices=["silueta", "caja"], default="silueta",
                   help="silueta: pixela solo la persona (modelo de segmentación); caja: el recuadro completo")
    p.add_argument("--modelo-seg", default=os.environ.get("VISION_MODELO_SEG"),
                   help="Pesos .pt de YOLO de segmentación (o VISION_MODELO_SEG); solo con --censura silueta")
    p.add_argument("--imgsz-seg", type=int, default=None,
                   help="Tamaño para la segmentación; por defecto 480 con GPU y 320 en CPU "
                        "(si una persona queda sin silueta se pixela su recuadro completo)")
    p.add_argument("--metricas", metavar="ARCHIVO.csv",
                   help="Escribe una fila por cuadro con fps y ms por etapa; al cerrar imprime promedio y p95")
    p.add_argument("--camara", default=evento.CAMARA, help="Identificador de cámara (o VISION_CAMARA)")
    p.add_argument("--sin-backend", action="store_true",
                   help="No enviar eventos al backend: solo imprimirlos o escribirlos en --salida")
    p.add_argument("--sin-ws", action="store_true",
                   help="No escuchar cambios de consentimiento por WebSocket /ws/obra")
    p.add_argument("--consentimientos-ejemplo", action="store_true",
                   help="Si el backend nunca responde, usar docs/ejemplos/consentimientos_vigentes.json "
                        "(solo para desarrollo; sin esta opción todos se censuran)")
    p.add_argument("--escenas", action="store_true",
                   help="Al ver una silla o escalera en una zona, captura una escena (foto censurada + profundidad) "
                        "para la simulación 3D y la envía a /api/escenas (contrato v1.3)")
    p.add_argument("--modelo-prof", default=os.environ.get("VISION_MODELO_PROF"),
                   help="Modelo de profundidad: carpeta local o id de Hugging Face (o VISION_MODELO_PROF); "
                        "por defecto depth-anything/Depth-Anything-V2-Small-hf")
    p.add_argument("--escenas-carpeta", metavar="CARPETA",
                   help="Además de enviarlas, guarda cada escena como un .json (privado: no subir al repo)")
    args = p.parse_args(argv)
    if not args.modelo:
        p.error("falta el modelo: usa --modelo C:\\ruta\\yolov8s-worldv2.pt o define la variable VISION_MODELO")
    if args.censura == "silueta" and not args.modelo_seg:
        p.error("falta el modelo de segmentación: usa --modelo-seg C:\\ruta\\yolo11n-seg.pt, "
                "define VISION_MODELO_SEG o usa --censura caja")
    return args


def log(msg: str) -> None:
    # A stderr, para que stdout quede solo con eventos JSONL.
    print(f"[vision] {msg}", file=sys.stderr, flush=True)


class Proceso:
    """Un cuadro entra sin censura y sale censurado; el original no sale de `procesar`."""

    def __init__(self, detector: Detector, consentimientos: Consentimientos, censor: censura.Censor, segmentador=None):
        self.detector = detector
        self.segmentador = segmentador  # None: censura por recuadro
        self._aviso_seg = False
        self.consentimientos = consentimientos
        self.censor = censor
        self.lector = qr.LectorQR()
        # El QR se lee en otro hilo mientras corre la detección (pyzbar y OpenCV sueltan el GIL).
        self._hilo_qr = ThreadPoolExecutor(max_workers=1, thread_name_prefix="qr")
        # La segmentación tampoco depende de la detección: corre en paralelo y se usa si hay personas.
        self._hilo_seg = ThreadPoolExecutor(max_workers=1, thread_name_prefix="seg")
        self.estado = reglas.Estado()
        self.tiempos: dict[str, float] = {}  # ms por etapa del último cuadro
        self.ultimo_qr: tuple[str, float] | None = None  # (texto, monotonic) para mostrarlo en la ventana

    def _leer_qr(self, cuadro):
        t0 = time.perf_counter()
        lecturas = self.lector.leer(cuadro)
        return lecturas, (time.perf_counter() - t0) * 1000

    def procesar(self, cuadro):
        t = time.monotonic()
        self.tiempos = tiempos = {}
        # El QR del casco se lee antes de pixelar: queda dentro del recuadro de la persona.
        # Nadie escribe en `cuadro` hasta `censura.aplicar`, después de esperar el QR y la segmentación.
        qr_pendiente = self._hilo_qr.submit(self._leer_qr, cuadro)
        seg_pendiente = self._hilo_seg.submit(self._mascaras_medidas, cuadro)
        with medir(tiempos, "deteccion"):
            detecciones = self.detector.detectar(cuadro)
        personas_det = [d for d in detecciones if d.clase == "person"]
        lecturas, tiempos["qr"] = qr_pendiente.result()
        if lecturas:
            self.ultimo_qr = (lecturas[0].texto, t)
        self.estado.ver_tracks([d.track for d in personas_det], t)
        self.estado.aplicar_qr(lecturas, personas_det, evento.ahora().hour, qr.clasificar, t)
        mascaras, tiempos["segmentacion"] = seg_pendiente.result()
        if not personas_det:
            mascaras = []
        with medir(tiempos, "censura"):
            decision = self.censor.decidir(
                detecciones, self.estado.trabajador_por_track, self.estado.qr_visto, self.consentimientos.vigentes(), t,
                mascaras=mascaras,
            )
        # Sobre el mismo arreglo: desde aquí no queda una versión sin censura en memoria
        # (ultralytics y la captura apuntan a este mismo arreglo, no a una copia).
        with medir(tiempos, "censura"):
            censura.aplicar(cuadro, decision)
        personas, peligros = reglas.evaluar_personas(
            detecciones, self.estado, decision.liberados, t, roles=self.consentimientos.roles()
        )
        return cuadro, detecciones, personas, peligros, decision, lecturas

    def cerrar(self) -> None:
        self._hilo_qr.shutdown(wait=True)
        self._hilo_seg.shutdown(wait=True)

    def _mascaras_medidas(self, cuadro):
        t0 = time.perf_counter()
        mascaras = self._mascaras(cuadro)
        return mascaras, (time.perf_counter() - t0) * 1000

    def _mascaras(self, cuadro):
        """Máscaras de personas, o None (censura por recuadro) si no hay segmentador o falla."""
        if self.segmentador is None:
            return None
        try:
            return self.segmentador.mascaras(cuadro)
        except Exception as e:
            if not self._aviso_seg:
                self._aviso_seg = True
                log(f"la segmentación falló ({type(e).__name__}: {e}); censuro por recuadro mientras falle")
            return None


def dibujar_qr(cuadro, lecturas):
    """Depuración: los QR leídos en este cuadro, en amarillo y con su texto."""
    for lectura in lecturas:
        x1, y1, x2, y2 = map(int, lectura.caja)
        cv2.rectangle(cuadro, (x1, y1), (x2, y2), COLOR_QR, 2)
        cv2.putText(cuadro, lectura.texto, (x1, y2 + 16), cv2.FONT_HERSHEY_SIMPLEX, 0.5, COLOR_QR, 1, cv2.LINE_AA)


QR_EN_PANTALLA_S = 4.0  # cuánto sigue a la vista el último QR leído


def dibujar(cuadro, detecciones, personas, decision, zona, fps, backend=None, ultimo_qr=None):
    por_track = {p["track"]: p for p in personas}
    for d in detecciones:
        x1, y1, x2, y2 = map(int, d.caja)
        if d.clase == "person":
            p = por_track.get(d.track)
            if p is None:  # sin número de seguimiento
                color, texto = (0, 0, 255), "censurada"
            else:
                ok = p["casco"] and p["chaleco"]
                color = (0, 200, 0) if ok else (0, 0, 255)
                # Solo una persona liberada muestra su código de trabajador.
                quien = p["trabajador"] if p["consentimiento"] else "censurada"
                texto = f"#{d.track} {quien} casco:{'si' if p['casco'] else 'no'} chaleco:{'si' if p['chaleco'] else 'no'}"
                if p["cerca_de"]:
                    texto += " cerca:" + ",".join(p["cerca_de"])
        else:
            color = COLORES.get(d.clase, COLOR_PELIGRO)
            texto = f"{d.clase} {d.conf:.2f}"
        cv2.rectangle(cuadro, (x1, y1), (x2, y2), color, 2)
        cv2.putText(cuadro, texto, (x1, max(15, y1 - 6)), cv2.FONT_HERSHEY_SIMPLEX, 0.5, color, 1, cv2.LINE_AA)
    lineas = [
        f"zona {zona or '-'}  {fps:.1f} fps",
        f"censuradas {decision.censuradas}  liberadas {decision.liberadas}",
    ]
    if backend is not None:
        lineas.append(f"backend {'conectado' if backend else 'SIN CONEXION'}")
    if ultimo_qr and time.monotonic() - ultimo_qr[1] < QR_EN_PANTALLA_S:
        lineas.append(f"QR leido: {ultimo_qr[0]}")
    for i, linea in enumerate(lineas):
        color = COLOR_QR if linea.startswith("QR") else (255, 255, 255)
        cv2.putText(cuadro, linea, (10, 28 + 30 * i), cv2.FONT_HERSHEY_SIMPLEX, 0.8, (0, 0, 0), 4, cv2.LINE_AA)
        cv2.putText(cuadro, linea, (10, 28 + 30 * i), cv2.FONT_HERSHEY_SIMPLEX, 0.8, color, 2, cv2.LINE_AA)


def main(argv=None) -> int:
    args = argumentos(argv)
    detector = Detector(args.modelo, imgsz=args.imgsz)
    log(f"modelo {args.modelo} en {detector.device}, imgsz {args.imgsz}")
    captura = Captura(args.fuente, parsear_resolucion(args.resolucion))
    log(f"fuente {args.fuente} ({captura.tipo}) a {captura.ancho_camara}x{captura.alto_camara}, {captura.fps_fuente:.0f} fps"
        + (f"; se procesa a {captura.ancho}x{captura.alto}" if captura.ancho != captura.ancho_camara else ""))
    segmentador = None
    if args.censura == "silueta":
        from segmentacion import Segmentador  # con --censura caja no se carga

        imgsz_seg = args.imgsz_seg or (480 if detector.gpu else 320)
        segmentador = Segmentador(args.modelo_seg, imgsz=imgsz_seg)
        log(f"censura por silueta con {args.modelo_seg} en {segmentador.device}, imgsz {imgsz_seg}")
    else:
        log("censura por recuadro")
    consentimientos = Consentimientos(camara=args.camara, usar_ejemplo=args.consentimientos_ejemplo).iniciar()
    censor = censura.Censor()
    log(f"consentimientos ({args.camara}) desde {consentimientos.url} cada {consentimientos.intervalo_s:.0f} s; margen de censura {censor.margen:.0%}")

    proceso = Proceso(detector, consentimientos, censor, segmentador)
    emisor = evento.Emisor(args.salida)
    enviador = None if args.sin_backend else Enviador().iniciar()
    ws_consentimientos = None
    if not args.sin_backend and not args.sin_ws:
        ws_consentimientos = EscuchaConsentimientosWS(
            camara=args.camara,
            on_consentimiento=consentimientos.aplicar_evento_ws,
        ).iniciar()
        log(f"escucha WS de consentimientos en {ws_consentimientos.ws_url}")
    log("sin envío al backend" if enviador is None else f"eventos a {enviador.url}")

    capturador = disparador = None
    if args.escenas:
        import escena

        disparador = escena.Disparador()
        capturador = escena.Capturador(
            escena.Profundidad(args.modelo_prof), carpeta=args.escenas_carpeta, enviar=not args.sin_backend,
            al_fallar=disparador.cancelar,
        ).iniciar()
        log("escenas activas: foto censurada + profundidad al ver silla o escalera en una zona"
            + (f"; copia en {args.escenas_carpeta}" if args.escenas_carpeta else ""))

    metricas = Metricas(args.metricas) if args.metricas else None
    fps = 0.0
    cuadros = 0
    t_inicio = t_prev = time.perf_counter()
    try:
        while True:
            tiempos = {}
            with medir(tiempos, "captura"):
                cuadro = captura.leer()
            if cuadro is None:
                break
            cuadro, detecciones, personas, peligros, decision, lecturas = proceso.procesar(cuadro)

            t = time.perf_counter()
            instantaneo = 1.0 / max(t - t_prev, 1e-6)
            fps = instantaneo if cuadros == 0 else 0.9 * fps + 0.1 * instantaneo
            t_prev = t
            cuadros += 1

            ev = evento.construir(
                fuente=captura.tipo,
                zona=proceso.estado.zona,
                fps=fps,
                personas=personas,
                peligros=peligros,
                camara=args.camara,
            )
            with medir(tiempos, "envio"):
                if emisor.quizas_emitir(ev) and enviador:
                    enviador.enviar(ev)

            if capturador:
                # `cuadro` ya está censurado (procesar lo pixeló en el mismo arreglo) y aún sin recuadros dibujados.
                peligros_escena = escena.peligros_de(detecciones)
                codigos = disparador.evaluar(proceso.estado.zona, [p["codigo"] for p in peligros_escena], time.monotonic())
                elegidos = [p for p in peligros_escena if p["codigo"] in codigos] if codigos else []
                if codigos and not elegidos:
                    # El disparador recuerda lo visto hace un momento, pero en este cuadro no está:
                    # sin peligro la escena se rechaza (400). Se reintenta cuando vuelva a verse.
                    disparador.cancelar(proceso.estado.zona, codigos)
                elif codigos:
                    if capturador.pedir(cuadro, elegidos, proceso.estado.zona, captura.tipo):
                        log(f"escena pedida: {', '.join(codigos)} en {proceso.estado.zona}")
                    else:
                        disparador.cancelar(proceso.estado.zona, codigos)

            salir = False
            if args.mostrar:
                with medir(tiempos, "dibujo"):
                    dibujar(cuadro, detecciones, personas, decision, proceso.estado.zona, fps,
                            None if enviador is None else enviador.conectado, proceso.ultimo_qr)
                    dibujar_qr(cuadro, lecturas)
                    cv2.imshow("Gremtech vision", cuadro)
                    salir = cv2.waitKey(1) & 0xFF in (ord("q"), 27)
            if metricas:
                metricas.registrar(ev["ts"], fps, {**proceso.tiempos, **tiempos}, len(personas),
                                   decision.censuradas, decision.liberadas)
            if salir:
                break
    except KeyboardInterrupt:
        pass
    finally:
        total = time.perf_counter() - t_inicio
        if cuadros:
            log(f"{cuadros} cuadros en {total:.1f} s: {cuadros / total:.1f} fps promedio")
        if metricas:
            if metricas.filas:
                log("tiempos por etapa:\n" + metricas.texto())
            metricas.cerrar()
        if ws_consentimientos:
            ws_consentimientos.detener()
        consentimientos.detener()
        if capturador:
            log(f"escenas: {capturador.hechas} hechas, {capturador.omitidas} omitidas por ocupado"
                + (f"; último problema: {capturador.ultimo_error}" if capturador.ultimo_error else ""))
            capturador.detener()
        if enviador:
            enviador.detener()
        proceso.cerrar()
        captura.cerrar()
        emisor.cerrar()
        if args.mostrar:
            cv2.destroyAllWindows()
    return 0


if __name__ == "__main__":
    sys.exit(main())
