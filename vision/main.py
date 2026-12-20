"""Agente de visión.

--modo terreno (por defecto): cámara -> YOLO-World + ByteTrack + QR -> censura -> evento `observacion`.
--modo area: vista de arriba que cuenta por zona sin identificar a nadie -> evento `area` cada 2 s (area.py).

Uso:
    $env:VISION_MODELO = "C:\\ruta\\a\\yolov8s-worldv2.pt"
    $env:VISION_MODELO_SEG = "C:\\ruta\\a\\yolo11n-seg.pt"
    python vision/main.py --fuente 0 --mostrar
    python vision/main.py --fuente obra.mp4 --modelo C:\\ruta\\modelo.pt --salida eventos.jsonl
    python vision/main.py --modo area --fuente obra.mp4 --zonas vision/zonas_ejemplo.json
"""

from __future__ import annotations

import argparse
import os
import sys
import time
import traceback
from concurrent.futures import ThreadPoolExecutor

import cv2

import censura
import dispositivo
import empresa
import evento
import qr
import reglas
import video
import video_remoto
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
    p = argparse.ArgumentParser(description="Agente de visión Gremtech")
    p.add_argument("--modo", choices=["terreno", "area"], default="terreno",
                   help="terreno: personas, QR y censura (evento observacion); area: vista de arriba que solo "
                        "cuenta por zona (evento area cada 2 s, contrato v1.4)")
    p.add_argument("--fuente", default="0",
                   help="Índice de webcam (0, 1, ...), ruta a un video o URL de una cámara por red "
                        "(p. ej. un celular en altura: http://... o rtsp://...)")
    p.add_argument("--repetir", action="store_true",
                   help="Con un archivo de video: vuelve al inicio al terminar (demo en bucle)")
    p.add_argument("--tiempo-real", action="store_true",
                   help="Con un archivo de video: lo reproduce a su velocidad saltando cuadros si la detección no alcanza")
    p.add_argument("--modelo", default=os.environ.get("VISION_MODELO"), help="Pesos .pt de YOLO-World (o VISION_MODELO)")
    p.add_argument("--resolucion", default="1440x1080",
                   help="Resolución pedida a la webcam (ANCHOxALTO); lo que pase de 1280 de ancho se reduce para procesar")
    p.add_argument("--imgsz", type=int, default=640)
    p.add_argument("--mostrar", action="store_true", help="Ventana con recuadros (q o Esc para salir)")
    p.add_argument("--salida", help="Archivo .jsonl para los eventos; si no se indica, se imprimen")
    p.add_argument("--censura", choices=["silueta", "caja"], default="silueta",
                   help="silueta: pixela solo la persona (modelo de segmentación); caja: el recuadro completo")
    p.add_argument("--modelo-epp", default=os.environ.get("VISION_MODELO_EPP"),
                   help="Pesos .pt de YOLO entrenado en Construction-PPE (o VISION_MODELO_EPP): agrega `epp` por "
                        "persona (casco, chaleco, guantes, lentes, calzado). Sin él, el evento sale como en v1.3")
    p.add_argument("--modelo-seg", default=os.environ.get("VISION_MODELO_SEG"),
                   help="Pesos .pt de YOLO de segmentación (o VISION_MODELO_SEG); solo con --censura silueta")
    p.add_argument("--imgsz-seg", type=int, default=None,
                   help="Tamaño para la segmentación; por defecto 480 con GPU y 320 en CPU "
                        "(si una persona queda sin silueta se pixela su recuadro completo)")
    p.add_argument("--dispositivo", choices=dispositivo.OPCIONES, default="auto",
                   help="auto, cpu o intel:gpu (esta última solo con modelos OpenVINO). "
                        "Los modelos pueden ser .pt o una carpeta exportada *_openvino_model")
    p.add_argument("--seg-cada", type=int, default=1, metavar="N",
                   help="Segmenta cada N cuadros; entre medio se reutilizan las siluetas (si calzan, IoU>0,3) o se pixela el recuadro")
    p.add_argument("--qr-cada", type=int, default=1, metavar="N",
                   help="Lee los QR cada N cuadros; entre medio no se renueva ningún QR visto")
    p.add_argument("--zona", metavar="Z-x", help="Zona inicial (p. ej. Z-B) hasta que se lea un QR ZONA:*, que después manda")
    p.add_argument("--metricas", metavar="ARCHIVO.csv",
                   help="Escribe una fila por cuadro con fps y ms por etapa; al cerrar imprime promedio y p95")
    p.add_argument("--camara", default=evento.CAMARA, help="Identificador de cámara (o VISION_CAMARA)")
    p.add_argument("--empresa", default=empresa.desde_entorno(), metavar="EMP-01",
                   help="Empresa de esta cámara (o VISION_EMPRESA): va como X-Empresa en toda petición al backend "
                        "(contrato v1.4, sección 0); sin ella el backend usa su empresa por defecto")
    p.add_argument("--zonas", metavar="ARCHIVO.json",
                   help="(modo area) Polígonos de zona [{zona, puntos: [[x, y], ...]}] en píxeles del cuadro "
                        "procesado; ver vision/zonas_ejemplo.json")
    p.add_argument("--marcar-zonas", action="store_true",
                   help="(modo area) Abre el primer cuadro para marcar los polígonos con clics y los guarda en --zonas")
    p.add_argument("--duracion", type=float, metavar="SEGUNDOS", help="Termina solo tras estos segundos (para medir)")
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
    p.add_argument("--video-puerto", type=int, nargs="?", const=video.PUERTO, default=None, metavar="PUERTO",
                   help=f"Sirve el video censurado en MJPEG en http://127.0.0.1:PUERTO/video para la pantalla En vivo "
                        f"({video.PUERTO} si no se indica; apagado por defecto). Solo loopback, máx. "
                        f"{video.FPS_MAX} fps y {video.MAX_CLIENTES} clientes")
    p.add_argument("--video-remoto", choices=video_remoto.CAMARAS, default=None,
                   help="Sube el video censurado al backend (BACKEND_URL) como cámara casco o altura, para que "
                        "todos los que abren la web lo vean; con la versión publicada define GREMTECH_CLAVE_ACCESO")
    args = p.parse_args(argv)
    try:
        args.empresa = empresa.normalizar(args.empresa)
    except ValueError as e:
        p.error(f"--empresa: {e}")
    if args.marcar_zonas and args.modo != "area":
        p.error("--marcar-zonas es del --modo area")
    if args.modo == "area":
        if not args.zonas:
            p.error("--modo area necesita --zonas ARCHIVO.json (o --zonas ARCHIVO.json --marcar-zonas para crearlo)")
        for opcion, valor in (("--escenas", args.escenas), ("--zona", args.zona), ("--escenas-carpeta", args.escenas_carpeta)):
            if valor:
                p.error(f"{opcion} no aplica en --modo area (las zonas salen de --zonas)")
    if args.zona is not None:
        m = qr.ZONA.match(f"ZONA:{args.zona.strip().upper()}")
        if not m:
            p.error(f"--zona {args.zona!r}: usa el formato Z-B (letras o números tras 'Z-')")
        args.zona = m.group(1)
    if args.video_remoto and args.video_puerto is not None:
        p.error("usa --video-puerto (solo este equipo) o --video-remoto (la web publicada), no los dos")
    if args.video_remoto and args.sin_backend:
        p.error("--video-remoto necesita el backend: quita --sin-backend")
    if args.video_puerto is not None and not 1 <= args.video_puerto <= 65535:
        p.error("--video-puerto debe estar entre 1 y 65535")
    if args.seg_cada < 1 or args.qr_cada < 1:
        p.error("--seg-cada y --qr-cada deben ser 1 o más")
    if not args.modelo:
        p.error("falta el modelo: usa --modelo C:\\ruta\\yolov8s-worldv2.pt o define la variable VISION_MODELO")
    if args.modo == "terreno" and args.censura == "silueta" and not args.modelo_seg:
        p.error("falta el modelo de segmentación: usa --modelo-seg C:\\ruta\\yolo11n-seg.pt, "
                "define VISION_MODELO_SEG o usa --censura caja")
    return args


def log(msg: str) -> None:
    # A stderr, para que stdout quede solo con eventos JSONL.
    print(f"[vision] {msg}", file=sys.stderr, flush=True)


class Proceso:
    """Un cuadro entra sin censura y sale censurado; el original no sale de `procesar`."""

    def __init__(self, detector: Detector, consentimientos: Consentimientos, censor: censura.Censor, segmentador=None,
                 seg_cada: int = 1, qr_cada: int = 1, detector_epp=None):
        self.detector = detector
        self.detector_epp = detector_epp  # None: sin `epp` en el evento
        self._aviso_epp = False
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
        self.seg_cada = max(1, seg_cada)
        self.qr_cada = max(1, qr_cada)
        self._cuadros = 0
        self.seg_nueva = True  # ¿la segmentación de este cuadro es de este mismo cuadro?
        self._mascaras_previas = []  # último resultado de la segmentación (None si falló)
        self._lecturas_previas = []  # solo para dibujar: nunca renuevan un QR visto
        # Dónde quedó el QR dentro del recuadro de cada persona (relativo), para taparlo en el video
        # también en los cuadros donde no se leyó mientras siga liberada (si no, sale nítido).
        self._qr_relativo: dict = {}
        self.cajas_qr_liberados: list = []

    def _leer_qr(self, cuadro):
        t0 = time.perf_counter()
        lecturas = self.lector.leer(cuadro)
        return lecturas, (time.perf_counter() - t0) * 1000

    def procesar(self, cuadro):
        t = time.monotonic()
        n, self._cuadros = self._cuadros, self._cuadros + 1
        self.tiempos = tiempos = {}
        # El QR del casco se lee antes de pixelar: queda dentro del recuadro de la persona.
        # Nadie escribe en `cuadro` hasta `censura.aplicar`, después de esperar el QR y la segmentación.
        # QR y segmentación corren en otros hilos mientras se detecta, cada uno en su cadencia.
        qr_pendiente = self._hilo_qr.submit(self._leer_qr, cuadro) if n % self.qr_cada == 0 else None
        nueva = self.seg_nueva = n % self.seg_cada == 0
        seg_pendiente = self._hilo_seg.submit(self._mascaras_medidas, cuadro) if nueva else None
        with medir(tiempos, "deteccion"):
            detecciones = self.detector.detectar(cuadro)
        # Las prendas se detectan sobre el cuadro sin pixelar (aún nadie lo ha tocado); si falla, ese
        # cuadro sale sin `epp` (no se inventa nada) y la censura no se ve afectada.
        detecciones_epp = None
        if self.detector_epp is not None:
            with medir(tiempos, "deteccion"):
                try:
                    detecciones_epp = self.detector_epp.detectar(cuadro)
                except Exception as e:
                    if not self._aviso_epp:
                        self._aviso_epp = True
                        log(f"el modelo de EPP falló ({type(e).__name__}: {e}); sin `epp` mientras falle")
        personas_det = [d for d in detecciones if d.clase == "person"]
        self.estado.ver_tracks([d.track for d in personas_det], t)
        if qr_pendiente is not None:
            lecturas, tiempos["qr"] = qr_pendiente.result()
            self._lecturas_previas = lecturas
            if lecturas:
                self.ultimo_qr = (lecturas[0].texto, t)
            self.estado.aplicar_qr(lecturas, personas_det, evento.ahora().hour, qr.clasificar, t)
            recordar_qr_en_personas(self._qr_relativo, lecturas, personas_det)
        else:
            # Los QR del cuadro anterior no se vuelven a aplicar: así `qr_visto` no se renueva
            # sin leer y una persona liberada sigue venciendo a los 3 s sin QR.
            lecturas = self._lecturas_previas
        if seg_pendiente is not None:
            # Siempre, aunque YOLO-World no haya visto a nadie: una silueta que no calza con
            # ninguna persona liberada se pixela igual (`Censor.decidir`).
            self._mascaras_previas, tiempos["segmentacion"] = seg_pendiente.result()
        # Entre segmentaciones se usa la silueta anterior solo si calza con el recuadro actual
        # (IoU > 0,3, `asignar_mascaras`); si no, esa persona sale con el recuadro completo.
        mascaras = self._mascaras_previas
        with medir(tiempos, "censura"):
            decision = self.censor.decidir(
                detecciones, self.estado.trabajador_por_track, self.estado.qr_visto, self.consentimientos.vigentes(), t,
                mascaras=mascaras, contar_huerfanas=nueva,
            )
        # Sobre el mismo arreglo: desde aquí no queda una versión sin censura en memoria
        # (ultralytics y la captura apuntan a este mismo arreglo, no a una copia).
        with medir(tiempos, "censura"):
            censura.aplicar(cuadro, decision)
        self.cajas_qr_liberados = cajas_qr_de_liberados(self._qr_relativo, personas_det, decision.liberados)
        personas, peligros = reglas.evaluar_personas(
            detecciones, self.estado, decision.liberados, t, roles=self.consentimientos.roles(),
            detecciones_epp=detecciones_epp, alto_cuadro=cuadro.shape[0],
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


def escena_permitida(proceso: "Proceso", decision) -> bool:
    """Una escena sale del cuadro censurado: solo si su censura no depende de siluetas viejas.

    Con --seg-cada > 1, una silueta de cuadros atrás calza con IoU > 0,3 pero puede dejar sin cubrir
    parte de una persona que se movió. Las escenas se capturan con silueta nueva o con recuadros completos.
    """
    return proceso.seg_nueva or not decision.siluetas


MARGEN_QR_VIDEO = 0.25  # margen al pixelar un QR leído en la copia del video


def servidor_video(args):
    """El servidor MJPEG solo existe con --video-puerto; sin la opción no se abre ningún puerto.

    Con --video-remoto no se abre ningún puerto: el video censurado sube al backend publicado.
    """
    if getattr(args, "video_remoto", None):
        return video_remoto.EnvioVideo(args.video_remoto, log=log).iniciar()
    if args.video_puerto is None:
        return None
    try:
        return video.ServidorVideo(args.video_puerto).iniciar()
    except OSError as e:
        raise SystemExit(f"[vision] no se pudo abrir el video en 127.0.0.1:{args.video_puerto} ({e}); "
                         "usa otro --video-puerto") from e


def caja_relativa(caja, persona):
    """Caja en fracciones del recuadro de la persona (0 a 1), para seguirla aunque la persona se mueva."""
    px1, py1, px2, py2 = persona
    ancho, alto = max(px2 - px1, 1e-6), max(py2 - py1, 1e-6)
    x1, y1, x2, y2 = caja
    return ((x1 - px1) / ancho, (y1 - py1) / alto, (x2 - px1) / ancho, (y2 - py1) / alto)


def proyectar(relativa, persona):
    px1, py1, px2, py2 = persona
    ancho, alto = px2 - px1, py2 - py1
    rx1, ry1, rx2, ry2 = relativa
    return (px1 + rx1 * ancho, py1 + ry1 * alto, px1 + rx2 * ancho, py1 + ry2 * alto)


def recordar_qr_en_personas(memoria: dict, lecturas, personas) -> None:
    """Guarda, por track, dónde se leyó su QR dentro de su recuadro (el último leído)."""
    for lectura in lecturas:
        p = reglas.persona_del_qr(lectura.centro, personas)
        if p is not None and p.track is not None:
            memoria[p.track] = caja_relativa(lectura.caja, p.caja)


def cajas_qr_de_liberados(memoria: dict, personas, liberados) -> list:
    """Cajas del QR de cada persona liberada en este cuadro; se olvida el de quien ya no está liberado."""
    for track in [k for k in memoria if k not in liberados]:
        del memoria[track]
    return [proyectar(memoria[p.track], p.caja) for p in personas if p.track in liberados and p.track in memoria]


def cuadro_para_video(cuadro, lecturas, cajas_qr=()):
    """Copia del cuadro ya censurado, con los QR también pixelados (no deben verse en la app).

    `cajas_qr`: dónde está el QR de cada persona liberada aunque en este cuadro no se haya leído.
    Se saca antes de `dibujar`: la copia nunca tiene recuadros, textos de QR, códigos ni tracks.
    """
    copia = cuadro.copy()
    cajas = [lectura.caja for lectura in lecturas] + list(cajas_qr)
    censura.pixelar(copia, [censura.con_margen(caja, MARGEN_QR_VIDEO) for caja in cajas])
    return copia


def publicar_video(servidor, proceso: "Proceso", decision, cuadro, lecturas, ts: str,
                   detecciones=None, personas=None) -> bool:
    """Publica el cuadro censurado. Con silueta vieja (--seg-cada > 1) no sale: queda el último con silueta nueva.

    Con `detecciones` se dibujan encima los trazos del análisis (recuadros, EPP, peligros y líneas guía). Van sobre
    la copia ya censurada y sin track, trabajador ni QR (`superposicion`); si el dibujo falla, sale el cuadro sin él.
    `VISION_SIN_TRAZOS=1` los apaga.
    """
    if not escena_permitida(proceso, decision) or not servidor.quiere_cuadro():
        return False
    copia = cuadro_para_video(cuadro, lecturas, getattr(proceso, "cajas_qr_liberados", ()))
    if detecciones is not None and not os.environ.get("VISION_SIN_TRAZOS"):
        try:
            import superposicion

            memoria = getattr(proceso, "memoria_peligros", None)
            if memoria is None:
                memoria = proceso.memoria_peligros = superposicion.MemoriaPeligros()
            superposicion.dibujar_terreno(copia, detecciones, personas or [], memoria, time.monotonic())
        except Exception as e:  # noqa: BLE001 - los trazos son estéticos: el cuadro ya está censurado
            log(f"no se pudieron dibujar los trazos del video: {type(e).__name__}: {e}")
    return servidor.publicar(copia, ts)


class Fallas:
    """Cuadros descartados por una excepción: avisa con el detalle la primera vez y después cada 5 s."""

    AVISO_S = 5.0

    def __init__(self):
        self.total = 0
        self._aviso = float("-inf")

    def registrar(self, error: Exception) -> None:
        self.total += 1
        ahora = time.monotonic()
        if self.total == 1:
            log("falló el proceso de un cuadro; se descarta y el video se suspende:\n"
                + "".join(traceback.format_exception(error)).rstrip())
            self._aviso = ahora
        elif ahora - self._aviso >= self.AVISO_S:
            log(f"siguen fallando cuadros ({self.total} en total): {type(error).__name__}: {error}")
            self._aviso = ahora


def procesar_cuadro(proceso: "Proceso", cuadro, servidor=None, ts: str | None = None):
    """(resultado de `procesar`, None) o (None, excepción). Si algo falla, el video se suspende (fallo cerrado)."""
    try:
        resultado = proceso.procesar(cuadro)
        if servidor is not None:
            censurado, detecciones, personas, _, decision, lecturas = resultado
            # Antes de `dibujar`: la copia sale sin textos de depuración (QR, códigos, tracks); solo lleva
            # los trazos genéricos de `superposicion`.
            with medir(proceso.tiempos, "video"):
                publicar_video(servidor, proceso, decision, censurado, lecturas, ts, detecciones, personas)
        return resultado, None
    except Exception as e:  # noqa: BLE001 - el cuadro se descarta y el bucle sigue
        if servidor is not None:
            servidor.suspender(f"{type(e).__name__}: {e}")
        return None, e


def dibujar_qr(cuadro, lecturas):
    """Depuración: los QR leídos en este cuadro, en amarillo y con su texto."""
    for lectura in lecturas:
        x1, y1, x2, y2 = map(int, lectura.caja)
        cv2.rectangle(cuadro, (x1, y1), (x2, y2), COLOR_QR, 2)
        cv2.putText(cuadro, lectura.texto, (x1, y2 + 16), cv2.FONT_HERSHEY_SIMPLEX, 0.5, COLOR_QR, 1, cv2.LINE_AA)


QR_EN_PANTALLA_S = 4.0  # cuánto sigue a la vista el último QR leído


def dibujar(cuadro, detecciones, personas, decision, zona, fps, backend=None, zona_inicial=False, ultimo_qr=None):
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
        f"zona {zona or '-'}{' (inicial)' if zona and zona_inicial else ''}  {fps:.1f} fps",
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


def iniciar_empresa(args) -> None:
    empresa.fijar(args.empresa)
    log(f"empresa {args.empresa}: X-Empresa en toda petición al backend" if args.empresa
        else "sin --empresa: el backend usa su empresa por defecto")


def main(argv=None) -> int:
    args = argumentos(argv)
    iniciar_empresa(args)
    if args.modo == "area":
        return main_area(args)
    detector = Detector(args.modelo, imgsz=args.imgsz, dispositivo=args.dispositivo)
    log(f"modelo {args.modelo} en {detector.device}, imgsz {args.imgsz}; seg cada {args.seg_cada}, QR cada {args.qr_cada}")
    captura = Captura(args.fuente, parsear_resolucion(args.resolucion), repetir=args.repetir, tiempo_real=args.tiempo_real)
    log(f"fuente {args.fuente} ({captura.tipo}) a {captura.ancho_camara}x{captura.alto_camara}, {captura.fps_fuente:.0f} fps"
        + (f"; se procesa a {captura.ancho}x{captura.alto}" if captura.ancho != captura.ancho_camara else ""))
    segmentador = None
    if args.censura == "silueta":
        from segmentacion import Segmentador  # con --censura caja no se carga

        imgsz_seg = args.imgsz_seg or (480 if detector.gpu else 320)
        segmentador = Segmentador(args.modelo_seg, imgsz=imgsz_seg, dispositivo=args.dispositivo)
        log(f"censura por silueta con {args.modelo_seg} en {segmentador.device}, imgsz {imgsz_seg}")
    else:
        log("censura por recuadro")
    consentimientos = Consentimientos(camara=args.camara, usar_ejemplo=args.consentimientos_ejemplo).iniciar()
    censor = censura.Censor()
    log(f"consentimientos ({args.camara}) desde {consentimientos.url} cada {consentimientos.intervalo_s:.0f} s; margen de censura {censor.margen:.0%}")

    detector_epp = None
    if args.modelo_epp:
        from epp import DetectorEpp

        detector_epp = DetectorEpp(args.modelo_epp, imgsz=args.imgsz, dispositivo=args.dispositivo)
        log(f"EPP por persona con {args.modelo_epp} en {detector_epp.device}")
    proceso = Proceso(detector, consentimientos, censor, segmentador, args.seg_cada, args.qr_cada, detector_epp)
    if args.zona:
        proceso.estado.fijar_zona_inicial(args.zona)
        log(f"zona inicial {args.zona} (hasta que se lea un QR ZONA:*)")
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
            al_fallar=disparador.cancelar, camara=args.camara,
        ).iniciar()
        log("escenas activas: foto censurada + profundidad al ver silla o escalera en una zona"
            + (f"; copia en {args.escenas_carpeta}" if args.escenas_carpeta else ""))

    servidor = servidor_video(args)
    if servidor:
        if isinstance(servidor, video_remoto.EnvioVideo):
            log(f"video censurado hacia {servidor.url} (máx. {video_remoto.FPS_REMOTO} fps)")
        else:
            log(f"video censurado en {servidor.url} (máx. {video.FPS_MAX} fps y {video.MAX_CLIENTES} clientes; "
                f"página de prueba en http://127.0.0.1:{servidor.puerto}/)")

    metricas = Metricas(args.metricas) if args.metricas else None
    fps = 0.0
    cuadros = 0
    fallas = Fallas()
    t_inicio = t_prev = time.perf_counter()
    try:
        while True:
            tiempos = {}
            with medir(tiempos, "captura"):
                cuadro = captura.leer()
            if cuadro is None:
                break
            ts_cuadro = evento.marca_tiempo() if servidor else None  # X-Ts: cuándo se capturó
            resultado, error = procesar_cuadro(proceso, cuadro, servidor, ts_cuadro)
            if error is not None:
                # Fallo cerrado: este cuadro no sale (ni evento ni video) y el video queda suspendido
                # hasta que un cuadro se procese bien.
                fallas.registrar(error)
                if args.duracion and time.perf_counter() - t_inicio >= args.duracion:
                    break
                continue
            cuadro, detecciones, personas, peligros, decision, lecturas = resultado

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
                pedidos = escena.intentar(disparador, capturador, proceso.estado.zona, escena.peligros_de(detecciones),
                                          escena_permitida(proceso, decision), cuadro, captura.tipo, time.monotonic())
                if pedidos:
                    log(f"escena pedida: {', '.join(pedidos)} en {proceso.estado.zona}")

            salir = False
            if args.mostrar:
                with medir(tiempos, "dibujo"):
                    dibujar(cuadro, detecciones, personas, decision, proceso.estado.zona, fps,
                            None if enviador is None else enviador.conectado, proceso.estado.zona_inicial,
                            proceso.ultimo_qr)
                    dibujar_qr(cuadro, lecturas)
                    cv2.imshow("Gremtech vision", cuadro)
                    salir = cv2.waitKey(1) & 0xFF in (ord("q"), 27)
            if metricas:
                metricas.registrar(ev["ts"], fps, {**proceso.tiempos, **tiempos}, len(personas),
                                   decision.censuradas, decision.liberadas)
            if salir or (args.duracion and time.perf_counter() - t_inicio >= args.duracion):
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
        if fallas.total:
            log(f"{fallas.total} cuadros descartados por fallas en el proceso")
        if servidor:
            log(f"video: {servidor.transmision.publicados} cuadros enviados")
            servidor.detener()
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



def procesar_area(detector, zonas, cuadro, censurar: bool, servidor=None, ts: str | None = None):
    """Como `procesar_cuadro`: (resultado, None) o (None, excepción) con el video suspendido (fallo cerrado)."""
    import area

    try:
        return area.procesar(detector, zonas, cuadro, censurar, servidor, ts), None
    except Exception as e:  # noqa: BLE001 - el cuadro se descarta y el bucle sigue
        if servidor is not None:
            servidor.suspender(f"{type(e).__name__}: {e}")
        return None, e


def marcar_zonas_area(args, detector, captura) -> int:
    import area

    cuadro = captura.leer()
    if cuadro is None:
        log("la fuente no entregó ningún cuadro")
        return 1
    # La ventana es local, pero igual se muestra con las personas pixeladas.
    area.pixelar_personas(cuadro, detector.detectar(cuadro))
    zonas = area.marcar_zonas(cuadro)
    if not zonas:
        log("no se marcó ninguna zona; no se guardó nada")
        return 1
    area.guardar_zonas(args.zonas, zonas, captura.ancho, captura.alto)
    log(f"{len(zonas)} zonas ({', '.join(z.nombre for z in zonas)}) guardadas en {args.zonas} "
        f"para un cuadro de {captura.ancho}x{captura.alto}")
    return 0


def main_area(args) -> int:
    """Vista de arriba (contrato v1.4, 1c): sin QR, sin tracks, sin consentimientos; cuenta por zona."""
    import area

    detector = Detector(args.modelo, imgsz=args.imgsz, dispositivo=args.dispositivo, clases=area.CLASES_AREA, seguir=False)
    log(f"modo area: modelo {args.modelo} en {detector.device}, imgsz {args.imgsz}, sin seguimiento ni QR")
    captura = Captura(args.fuente, parsear_resolucion(args.resolucion), repetir=args.repetir, tiempo_real=args.tiempo_real)
    log(f"fuente {args.fuente} a {captura.ancho_camara}x{captura.alto_camara}; se procesa a {captura.ancho}x{captura.alto}")
    if args.marcar_zonas:
        try:
            return marcar_zonas_area(args, detector, captura)
        finally:
            captura.cerrar()
    try:
        zonas = area.cargar_zonas(args.zonas, captura.ancho, captura.alto)
    except ValueError as e:
        captura.cerrar()
        raise SystemExit(f"[vision] --zonas: {e}") from e
    log(f"zonas: {', '.join(z.nombre for z in zonas)}; evento area cada {area.INTERVALO_S:.0f} s; "
        f"detalle suficiente desde {area.ALTURA_MIN_PX} px de altura")

    emisor = evento.Emisor(args.salida)
    enviador = None if args.sin_backend else Enviador().iniciar()
    log("sin envío al backend" if enviador is None else f"eventos a {enviador.url}")
    servidor = servidor_video(args)
    if servidor:
        log(f"video en {servidor.url}: toda persona sale pixelada con su recuadro completo")
    censurar = args.mostrar or servidor is not None
    acumulador = area.Acumulador(zonas)
    metricas = Metricas(args.metricas) if args.metricas else None
    fallas = Fallas()
    resumen = None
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
            ts_cuadro = evento.marca_tiempo() if servidor else None
            with medir(tiempos, "deteccion"):
                resultado, error = procesar_area(detector, zonas, cuadro, censurar, servidor, ts_cuadro)
            if error is not None:
                fallas.registrar(error)
                if args.duracion and time.perf_counter() - t_inicio >= args.duracion:
                    break
                continue
            detecciones, conteo = resultado

            t = time.perf_counter()
            instantaneo = 1.0 / max(t - t_prev, 1e-6)
            fps = instantaneo if cuadros == 0 else 0.9 * fps + 0.1 * instantaneo
            t_prev = t
            cuadros += 1

            acumulador.agregar(conteo, time.monotonic())
            ev = None
            if acumulador.listo(time.monotonic()):
                resumen = acumulador.resumir()
                ev = area.construir_evento(resumen, fps, args.camara)
                with medir(tiempos, "envio"):
                    if emisor.quizas_emitir(ev) and enviador:
                        enviador.enviar(ev)

            salir = False
            if args.mostrar:
                with medir(tiempos, "dibujo"):
                    area.dibujar(cuadro, detecciones, zonas, resumen, fps)
                    cv2.imshow("Gremtech vision (area)", cuadro)
                    salir = cv2.waitKey(1) & 0xFF in (ord("q"), 27)
            if metricas:
                personas = sum(c.personas for c in conteo.values())
                metricas.registrar(ev["ts"] if ev else evento.marca_tiempo(), fps, tiempos, personas,
                                   personas if censurar else 0, 0)
            if salir or (args.duracion and time.perf_counter() - t_inicio >= args.duracion):
                break
    except KeyboardInterrupt:
        pass
    finally:
        total = time.perf_counter() - t_inicio
        if cuadros:
            log(f"{cuadros} cuadros en {total:.1f} s: {cuadros / total:.1f} fps promedio")
        if fallas.total:
            log(f"{fallas.total} cuadros descartados por fallas en el proceso")
        if metricas:
            if metricas.filas:
                log("tiempos por etapa:\n" + metricas.texto())
            metricas.cerrar()
        if servidor:
            log(f"video: {servidor.transmision.publicados} cuadros enviados")
            servidor.detener()
        if enviador:
            enviador.detener()
        captura.cerrar()
        emisor.cerrar()
        if args.mostrar:
            cv2.destroyAllWindows()
    return 0


if __name__ == "__main__":
    sys.exit(main())
