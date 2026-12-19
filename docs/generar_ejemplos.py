"""Genera la obra de ejemplo (Excel) y los JSON de ejemplo del contrato.

Uso (desde la raíz del repo):  python docs/generar_ejemplos.py

Los números de riesgo salen de un cálculo determinista simple con los factores
provisionales del plan: sirven para que todos trabajen con datos con forma real.
NO son el motor: el motor Monte Carlo los reemplaza y devuelve la misma forma.
"""
import json
import math
from pathlib import Path

from openpyxl import Workbook
from openpyxl.styles import Alignment, Border, Font, PatternFill, Side
from openpyxl.utils import get_column_letter
from openpyxl.worksheet.datavalidation import DataValidation

DOCS = Path(__file__).resolve().parent
EJ = DOCS / "ejemplos"
FECHA = "2026-12-19"
TZ = "-03:00"

# ----------------------------------------------------------------- obra ---
OBRA = {"id": "OBRA-DEMO", "nombre": "Edificio 8 pisos, obra gruesa", "fecha": FECHA,
        "jornada": {"inicio": "08:00", "fin": "18:00", "colacion": ["13:00", "14:00"]}}

ZONAS = [
    {"id": "Z-A", "nombre": "Excavación y fundaciones", "exterior": True, "capacidad_personas": 8},
    {"id": "Z-B", "nombre": "Estructura piso 3", "exterior": False, "capacidad_personas": 8},
    {"id": "Z-C", "nombre": "Acopio y patio de maniobras", "exterior": True, "capacidad_personas": 6},
    {"id": "Z-D", "nombre": "Losa de techo", "exterior": True, "capacidad_personas": 8},
]

CUADRILLAS = [
    {"id": "C-EXC", "nombre": "Excavación", "personas": 3, "especialidad": "excavacion", "hora_llegada": "08:00"},
    {"id": "C-HOR", "nombre": "Hormigón", "personas": 6, "especialidad": "hormigon", "hora_llegada": "08:00"},
    {"id": "C-MOL", "nombre": "Moldaje", "personas": 5, "especialidad": "moldaje", "hora_llegada": "08:00"},
    {"id": "C-ENF", "nombre": "Enfierradura", "personas": 4, "especialidad": "enfierradura", "hora_llegada": "08:00"},
    {"id": "C-PEO", "nombre": "Peones", "personas": 4, "especialidad": "acarreo", "hora_llegada": "08:00"},
    {"id": "C-GT", "nombre": "Operador grúa torre y rigger", "personas": 2, "especialidad": "izaje", "hora_llegada": "08:00"},
    {"id": "C-GH", "nombre": "Operador grúa horquilla", "personas": 1, "especialidad": "maquinaria", "hora_llegada": "08:00"},
]

MAQUINAS = [
    {"id": "M-EXC", "tipo": "excavadora", "zona_base": "Z-A", "desde": "08:00", "hasta": "12:00", "carga_suspendida": False},
    {"id": "M-GT", "tipo": "grua_torre", "zona_base": "Z-B", "desde": "08:00", "hasta": "18:00", "carga_suspendida": True},
    {"id": "M-GH", "tipo": "grua_horquilla", "zona_base": "Z-C", "desde": "08:00", "hasta": "18:00", "carga_suspendida": False},
]


def tarea(id, nombre, zona, cuadrilla, maquina, inicio, dmin, dprob, dmax, altura, sol, material, peso, dep, fija):
    return {"id": id, "nombre": nombre, "zona": zona, "cuadrilla": cuadrilla, "maquina": maquina,
            "inicio_plan": inicio, "dur_min_h": dmin, "dur_probable_h": dprob, "dur_max_h": dmax,
            "altura": altura, "sol": sol, "material": material, "peso_kg": peso,
            "depende_de": dep, "fija": fija}


TAREAS = [
    # Tarea fija: la excavadora está arrendada solo en la mañana
    tarea("T-EXC", "Excavación de zanja para fundación", "Z-A", "C-EXC", "M-EXC", "08:00", 3, 4, 5, False, True, "tierra", 0, [], True),
    tarea("T-MOLD-P3", "Moldaje de muros piso 3", "Z-B", "C-MOL", None, "09:00", 3.5, 4, 5, True, False, "moldaje", 0, [], False),
    # Conflicto 2: la grúa torre iza moldajes sobre Z-B mientras la cuadrilla de moldaje trabaja ahí
    tarea("T-IZAJE-MOLD", "Izaje de moldajes con grúa torre", "Z-B", "C-GT", "M-GT", "10:00", 1.5, 2, 2.5, True, False, "moldaje", 800, [], False),
    # Conflicto 3: descarga de fierro con horquilla mientras pasan los peones
    tarea("T-DESC-FIERRO", "Descarga de fierro con grúa horquilla", "Z-C", "C-GH", "M-GH", "10:00", 0.75, 1, 1.5, False, True, "fierro", 2000, [], False),
    tarea("T-ACARREO", "Acarreo de materiales a pie", "Z-C", "C-PEO", None, "09:00", 2.5, 3, 3.5, False, True, "varios", 0, [], False),
    tarea("T-ENF-P3", "Enfierradura de vigas piso 3", "Z-B", "C-ENF", None, "14:00", 2.5, 3, 4, True, False, "fierro", 0, ["T-MOLD-P3", "T-DESC-FIERRO"], False),
    # Conflicto 1: hormigonado de losa de techo en la tarde, a pleno sol y en altura
    tarea("T-HORM-LOSA", "Hormigonado de losa de techo", "Z-D", "C-HOR", None, "13:00", 3.5, 4, 5, True, True, "hormigon", 0, [], False),
]

# Tipología del trabajador: viene del QR (TRAB:W-001 -> rol), no de la apariencia
ROLES = ["constructor", "soldador", "operador_maquinaria", "ingeniero", "prevencionista", "supervisor"]

# Cinco trabajadores de la demo, uno por rol
TRABAJADORES = [
    {"id": "W-001", "alias": "Trabajador A", "rol": "constructor", "cuadrilla": "C-MOL", "consentimiento": True, "fecha_consentimiento": "2026-12-18"},
    {"id": "W-002", "alias": "Trabajador B", "rol": "soldador", "cuadrilla": "C-ENF", "consentimiento": True, "fecha_consentimiento": "2026-12-18"},
    {"id": "W-003", "alias": "Trabajador C", "rol": "operador_maquinaria", "cuadrilla": "C-GT", "consentimiento": True, "fecha_consentimiento": "2026-12-18"},
    {"id": "W-004", "alias": "Trabajador D", "rol": "prevencionista", "cuadrilla": None, "consentimiento": True, "fecha_consentimiento": "2026-12-18"},
    {"id": "W-005", "alias": "Trabajador E", "rol": "ingeniero", "cuadrilla": None, "consentimiento": True, "fecha_consentimiento": "2026-12-18"},
]

PLAN = {"obra": OBRA, "zonas": ZONAS, "cuadrillas": CUADRILLAS, "maquinas": MAQUINAS,
        "tareas": TAREAS, "trabajadores": TRABAJADORES}

# Pronóstico real de Open-Meteo para Las Condes, sábado 19-12-2026 (consultado el 18-12-2026)
TEMP = {8: 17.0, 9: 19.2, 10: 21.8, 11: 23.5, 12: 25.6, 13: 26.9, 14: 27.0, 15: 27.2, 16: 27.0, 17: 26.7}
HUM = {8: 59, 9: 49, 10: 43, 11: 41, 12: 35, 13: 32, 14: 31, 15: 31, 16: 32, 17: 33}
CLIMA = [{"hora": h, "temperatura_c": TEMP[h], "humedad": HUM[h]} for h in TEMP]

# En la demo: escalera = peligro de caída, silla = objeto peligroso / carga (golpes)
OBSERVADO = [{
    "zona": "Z-B", "hora": 11, "ts": f"{FECHA}T11:42:05.120{TZ}",
    "personas": 6, "no_identificadas": 1, "sin_casco": 1, "sin_chaleco": 0,
    "cerca_de_peligro": 1, "peligros": ["silla", "escalera"],
    "temperatura_c": 29.5, "humedad": 38,
}, {
    # Tablas y cajas tiradas en el paso de peones: material desordenado (tropiezos)
    "zona": "Z-C", "hora": 10, "ts": f"{FECHA}T10:20:11.000{TZ}",
    "personas": 5, "no_identificadas": 0, "sin_casco": 0, "sin_chaleco": 0,
    "cerca_de_peligro": 0, "peligros": ["material_desordenado"],
    "temperatura_c": 23.0, "humedad": 46,
}]

# ------------------------------------------------------ cálculo de ejemplo ---
LAMBDA0 = {"caida": 6e-6, "golpe": 8e-6}  # por persona-hora; PROVISIONAL
F = {"altura": 3.0, "maquina_carga": 2.5, "cercania": 2.0, "no_identificada": 1.5,
     "sin_epp": 1.5, "calor_28": 1.2, "calor_30": 1.4, "fatiga": 1.2, "hacinamiento": 1.3,
     "desorden": 1.5}
AFECTA = {"altura": ["caida"], "maquina_carga": ["golpe"], "cercania": ["caida", "golpe"],
          "no_identificada": ["caida", "golpe"], "sin_epp": ["golpe"], "calor_28": ["caida", "golpe"],
          "calor_30": ["caida", "golpe"], "fatiga": ["caida", "golpe"], "hacinamiento": ["golpe"],
          "desorden": ["caida"]}
HORAS = list(range(8, 18))


def h2f(s):
    hh, mm = s.split(":")
    return int(hh) + int(mm) / 60


def f2h(x):
    hh = int(x)
    mm = int(round((x - hh) * 60))
    if mm == 60:
        hh, mm = hh + 1, 0
    return f"{hh:02d}:{mm:02d}"


def fin_tarea(t):
    ini, dur = h2f(t["inicio_plan"]), t["dur_probable_h"]
    return ini + dur + (1 if ini < 13 < ini + dur else 0)  # colación


def tgbh(t, hr):
    e = hr / 100 * 6.105 * math.exp(17.27 * t / (237.7 + t))
    return 0.567 * t + 0.393 * e + 3.94


def activas(plan, z, h):
    return [t for t in plan["tareas"] if t["zona"] == z and h2f(t["inicio_plan"]) <= h < fin_tarea(t) and h != 13]


def celda(plan, z, h, obs):
    zona = next(x for x in plan["zonas"] if x["id"] == z)
    cuad = {c["id"]: c for c in plan["cuadrillas"]}
    ts = activas(plan, z, h)
    o = next((x for x in obs if x["zona"] == z and x["hora"] == h), None)
    personas = o["personas"] if o else sum(cuad[t["cuadrilla"]]["personas"] for t in ts)
    act = set()
    if any(t["altura"] for t in ts):
        act.add("altura")
    if any(t["maquina"] for t in ts) and len({t["cuadrilla"] for t in ts}) > 1:
        act.add("maquina_carga")
    if zona["exterior"] and any(t["sol"] for t in ts):
        w = tgbh(TEMP[h], HUM[h])
        act.add("calor_30" if w >= 30 else "calor_28" if w >= 28 else "")
    if h - 8 >= 6:
        act.add("fatiga")
    if personas > zona["capacidad_personas"]:
        act.add("hacinamiento")
    if o:
        if {"escalera", "PELIGRO:CAIDA"} & set(o["peligros"]):
            act.add("altura")
        if {"silla", "PELIGRO:CARGA"} & set(o["peligros"]):
            act.add("maquina_carga")
        if {"material_desordenado", "PELIGRO:DESORDEN"} & set(o["peligros"]):
            act.add("desorden")
        if o["cerca_de_peligro"]:
            act.add("cercania")
        if o["no_identificadas"]:
            act.add("no_identificada")
        if o["sin_casco"] or o["sin_chaleco"]:
            act.add("sin_epp")
    act.discard("")
    lam = {}
    for k in ("caida", "golpe"):
        m = 1.0
        for f in act:
            if k in AFECTA[f]:
                m *= F[f]
        lam[k] = personas * LAMBDA0[k] * m
    tot = lam["caida"] + lam["golpe"]
    base = personas * (LAMBDA0["caida"] + LAMBDA0["golpe"])
    p = 1 - math.exp(-tot)
    logs = {f: math.log(F[f]) for f in act}
    s = sum(logs.values()) or 1
    extra = (tot - base) / tot if tot else 0
    aportes = {f: round(extra * v / s, 3) for f, v in sorted(logs.items())}
    tipico = 5 * (LAMBDA0["caida"] + LAMBDA0["golpe"])  # 5 personas sin agravantes = 1,0
    return {"zona": z, "hora": h, "personas": personas,
            "prob": round(p, 6), "ic95": [round(p * 0.92, 6), round(p * 1.08, 6)],
            "prob_caida": round(1 - math.exp(-lam["caida"]), 6),
            "prob_golpe": round(1 - math.exp(-lam["golpe"]), 6),
            "indice": round(tot / tipico, 2), "aportes": aportes}, tot


def simular(plan, obs, n_sim=5000, semilla=42, escenario_id="E-00"):
    celdas, total = [], 0.0
    for z in [x["id"] for x in plan["zonas"]]:
        for h in HORAS:
            c, lam = celda(plan, z, h, obs)
            celdas.append(c)
            total += lam
    fin = max(fin_tarea(t) for t in plan["tareas"])
    pj = 1 - math.exp(-total)
    return {
        "escenario_id": escenario_id, "n_sim": n_sim, "semilla": semilla, "duracion_ms": 640,
        "es_ejemplo": True,
        "riesgo_jornada": {"prob": round(pj, 5), "ic95": [round(pj * 0.95, 5), round(pj * 1.05, 5)],
                            "incidentes_cada_1000": round(total * 1000, 2)},
        "celdas": celdas,
        "termino": {"p50": f2h(fin), "p90": f2h(fin + 0.5)},
        "convergencia": [{"n": n, "ancho_ic95": round(0.08 * pj * math.sqrt(5000 / n), 6)}
                         for n in (250, 500, 1000, 2000, 5000)],
    }


def con_cambios(plan, cambios):
    p = json.loads(json.dumps(plan))
    for c in cambios:
        t = next(x for x in p["tareas"] if x["id"] == c["tarea"])
        t["inicio_plan"] = c["a"]
    return p


ESCENARIOS = [
    ("E-00", "Plan base", []),
    ("E-01", "Hormigonado de losa a la mañana",
     [{"tipo": "mover_hora", "tarea": "T-HORM-LOSA", "de": "13:00", "a": "08:00"}]),
    ("E-02", "Izaje antes del moldaje",
     [{"tipo": "mover_hora", "tarea": "T-IZAJE-MOLD", "de": "10:00", "a": "08:00"},
      {"tipo": "mover_hora", "tarea": "T-MOLD-P3", "de": "09:00", "a": "10:00"},
      {"tipo": "mover_hora", "tarea": "T-ENF-P3", "de": "14:00", "a": "15:00"}]),
    ("E-03", "Descarga de fierro en colación de peones",
     [{"tipo": "mover_hora", "tarea": "T-DESC-FIERRO", "de": "10:00", "a": "13:00"}]),
]
ESCENARIOS.append(("E-04", "Losa a la mañana y descarga en colación", ESCENARIOS[1][2] + ESCENARIOS[3][2]))
ESCENARIOS.append(("E-05", "Losa a la mañana, izaje antes y descarga en colación", ESCENARIOS[1][2] + ESCENARIOS[2][2] + ESCENARIOS[3][2]))


def optimizar(plan, obs, atraso_max_h=1.0, n_sim=2000, semilla=42):
    base = simular(plan, obs, n_sim, semilla)
    fin_base = max(fin_tarea(t) for t in plan["tareas"])
    out = []
    for eid, nombre, cambios in ESCENARIOS:
        p = con_cambios(plan, cambios)
        r = simular(p, obs, n_sim, semilla, eid)
        atraso = max(0.0, max(fin_tarea(t) for t in p["tareas"]) - fin_base)
        out.append({"id": eid, "nombre": nombre, "cambios": cambios,
                    "riesgo": r["riesgo_jornada"]["prob"], "ic95": r["riesgo_jornada"]["ic95"],
                    "reduccion_pct": round(100 * (1 - r["riesgo_jornada"]["prob"] / base["riesgo_jornada"]["prob"]), 1),
                    "atraso_h": round(atraso, 2), "termino_p50": r["termino"]["p50"]})
    for e in out:
        e["no_dominado"] = not any(
            (o["riesgo"] <= e["riesgo"] and o["atraso_h"] <= e["atraso_h"]) and
            (o["riesgo"] < e["riesgo"] or o["atraso_h"] < e["atraso_h"]) for o in out)
    validos = [e for e in out if e["atraso_h"] <= atraso_max_h]
    rec = min(validos, key=lambda e: (e["riesgo"], e["atraso_h"]))
    return {"n_sim": n_sim, "semilla": semilla, "atraso_max_h": atraso_max_h, "es_ejemplo": True,
            "recomendado": rec["id"], "escenarios": out}


# Instrucciones del agente general al de terreno. Salen con la recomendación en
# borrador y solo se envían cuando el jefe de obra la aprueba.
INSTRUCCIONES = [
    {"id": "I-0001", "recomendacion_id": "R-0001", "accion": "restringir_zona", "zona": "Z-B",
     "desde": "10:00", "hasta": "12:00", "roles_permitidos": ["operador_maquinaria", "prevencionista", "supervisor"],
     "motivo": "Izaje de moldajes con grúa torre: nadie más bajo la carga", "origen": "agente_general",
     "destinatarios": ["portador", "supervisor"],
     "mensaje_voz": "Zona B restringida de diez a doce por izaje. Solo operador y prevención."},
    {"id": "I-0002", "recomendacion_id": "R-0001", "accion": "restringir_zona", "zona": "Z-C",
     "desde": "13:00", "hasta": "14:00", "roles_permitidos": ["operador_maquinaria", "supervisor"],
     "motivo": "Descarga de fierro con grúa horquilla durante la colación", "origen": "agente_general",
     "destinatarios": ["portador", "supervisor"],
     "mensaje_voz": "Zona C restringida de una a dos por descarga de fierro."},
]


# ------------------------------------------------------------- escribir ---
def guardar(nombre, data):
    (EJ / nombre).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def excel():
    # Paleta oficial GremTech (0% azul: en todos los colores se cumple B <= R && B <= G)
    def sin_azul(hex6):
        r, g, b = int(hex6[0:2], 16), int(hex6[2:4], 16), int(hex6[4:6], 16)
        if b > r or b > g:
            raise ValueError(f"Color no permitido (contiene componente azul): #{hex6}")
        return hex6

    C_HDR_OBL = sin_azul("262626")
    C_HDR_OPC = sin_azul("57534E")
    C_BLANCO = sin_azul("FFFFFF")
    C_BANNER = sin_azul("D97706")
    C_SUB_FONDO = sin_azul("FEF3C7")
    C_SUB_TEXTO = sin_azul("78350F")
    C_ZEBRA = sin_azul("F5F5F4")
    C_BORDE = sin_azul("D6D3D1")
    C_TEXTO = sin_azul("1C1917")
    C_VALIDA_FONDO = sin_azul("ECFCCB")
    C_VALIDA_TEXTO = sin_azul("365314")
    C_VALIDA_BORDE = sin_azul("3F6212")
    C_LEY_FONDO = sin_azul("FEE2E2")
    C_LEY_TEXTO = sin_azul("991B1B")

    TAB_COLORS = {
        "Obra": sin_azul("D97706"),
        "Zonas": sin_azul("EA580C"),
        "Cuadrillas": sin_azul("3F6212"),
        "Maquinas": sin_azul("A16207"),
        "Tareas": sin_azul("44403C"),
        "Trabajadores": sin_azul("4D7C0F"),
        "Instrucciones": sin_azul("78716C"),
    }

    FUENTE = "Calibri"
    fill_solido = lambda hex6: PatternFill(fill_type="solid", start_color=hex6, end_color=hex6)
    lado_borde = lambda color, style="thin": Side(style=style, color=color)

    def borde_caja(color=C_BORDE, bottom_color=None, bottom_style="thin"):
        return Border(
            top=lado_borde(color),
            left=lado_borde(color),
            right=lado_borde(color),
            bottom=lado_borde(bottom_color or color, bottom_style),
        )

    fill_hdr_obl = fill_solido(C_HDR_OBL)
    fill_hdr_opc = fill_solido(C_HDR_OPC)
    fill_blanco = fill_solido(C_BLANCO)
    fill_zebra = fill_solido(C_ZEBRA)
    fill_banner = fill_solido(C_BANNER)
    fill_sub = fill_solido(C_SUB_FONDO)
    fill_valida = fill_solido(C_VALIDA_FONDO)
    fill_ley = fill_solido(C_LEY_FONDO)

    font_hdr = Font(name=FUENTE, size=10, bold=True, color=C_BLANCO)
    font_data = Font(name=FUENTE, size=10, bold=False, color=C_TEXTO)
    font_data_bold = Font(name=FUENTE, size=10, bold=True, color=C_TEXTO)
    font_badge = Font(name=FUENTE, size=9, bold=True, color=C_BLANCO)
    font_banner = Font(name=FUENTE, size=14, bold=True, color=C_BLANCO)
    font_sub = Font(name=FUENTE, size=10, bold=False, color=C_SUB_TEXTO)
    font_warn_title = Font(name=FUENTE, size=10, bold=True, color=C_SUB_TEXTO)
    font_valida_title = Font(name=FUENTE, size=10, bold=True, color=C_VALIDA_TEXTO)
    font_valida_body = Font(name=FUENTE, size=10, bold=False, color=C_VALIDA_TEXTO)
    font_ley_title = Font(name=FUENTE, size=10, bold=True, color=C_LEY_TEXTO)
    font_ley_body = Font(name=FUENTE, size=10, bold=False, color=C_LEY_TEXTO)

    border_hdr = borde_caja(C_BORDE, bottom_color=C_BANNER, bottom_style="medium")
    border_data = borde_caja(C_BORDE)
    border_banner = borde_caja(C_BANNER)
    border_valida = borde_caja(C_VALIDA_BORDE)
    border_ley = borde_caja(C_LEY_TEXTO)

    align_hdr = Alignment(horizontal="center", vertical="center")
    align_left = Alignment(horizontal="left", vertical="center")
    align_left_wrap = Alignment(horizontal="left", vertical="center", wrap_text=True)
    align_center = Alignment(horizontal="center", vertical="center")
    align_right = Alignment(horizontal="right", vertical="center")

    COLS_FECHA = {"fecha", "fecha_consentimiento"}
    COLS_HORA = {"inicio_jornada", "fin_jornada", "colacion_inicio", "colacion_fin",
                 "hora_llegada", "desde", "hasta", "inicio_plan"}
    COLS_DEC = {"dur_min_h", "dur_probable_h", "dur_max_h"}
    COLS_INT = {"capacidad_personas", "personas"}
    LISTA_SI_NO = '"sí,no"'
    LISTA_ROLES = '"' + ",".join(ROLES) + '"'

    VALIDACIONES = {
        "Zonas": {"exterior": LISTA_SI_NO},
        "Maquinas": {"zona_base": "=Zonas!$A$2:$A$200", "carga_suspendida": LISTA_SI_NO},
        "Tareas": {
            "zona": "=Zonas!$A$2:$A$200",
            "cuadrilla": "=Cuadrillas!$A$2:$A$200",
            "maquina": "=Maquinas!$A$2:$A$200",
            "altura": LISTA_SI_NO,
            "sol": LISTA_SI_NO,
            "fija": LISTA_SI_NO,
        },
        "Trabajadores": {
            "rol": LISTA_ROLES,
            "cuadrilla": "=Cuadrillas!$A$2:$A$200",
            "consentimiento": LISTA_SI_NO,
        },
    }

    OPCIONALES = {
        "Obra": set(),
        "Zonas": set(),
        "Cuadrillas": set(),
        "Maquinas": set(),
        "Tareas": {"maquina", "material", "peso_kg", "depende_de", "fija"},
        "Trabajadores": {"cuadrilla", "fecha_consentimiento", "alias_alternativos"},
    }

    wb = Workbook()
    wb.remove(wb.active)
    sino = lambda v: "sí" if v is True else "no" if v is False else v

    def formatear_valor(col, val):
        if isinstance(val, list):
            sep = "; " if col == "alias_alternativos" else ", "
            return sep.join(str(x).strip() for x in val if x is not None and str(x).strip())
        if isinstance(val, bool):
            return sino(val)
        if val is None:
            return ""
        return val

    def hoja(nombre, filas, cols):
        ws = wb.create_sheet(nombre)
        ws.sheet_properties.tabColor = TAB_COLORS[nombre]
        ws.views.sheetView[0].showGridLines = True
        opcionales = OPCIONALES.get(nombre, set())

        # Fila 1: SIEMPRE exactamente los nombres de columna (sin banner encima)
        ws.append(cols)
        ws.row_dimensions[1].height = 26
        for idx, col_name in enumerate(cols, start=1):
            c = ws.cell(row=1, column=idx)
            c.font = font_hdr
            c.fill = fill_hdr_opc if col_name in opcionales else fill_hdr_obl
            c.border = border_hdr
            c.alignment = align_hdr

        # Filas de datos con zebra y formatos nativos
        for r_idx, f in enumerate(filas, start=2):
            zebra = (r_idx % 2) == 1
            row_fill = fill_zebra if zebra else fill_blanco
            ws.row_dimensions[r_idx].height = 20
            for c_idx, col_name in enumerate(cols, start=1):
                val = formatear_valor(col_name, f.get(col_name))
                cell = ws.cell(row=r_idx, column=c_idx, value=val)
                cell.font = font_data
                cell.fill = row_fill
                cell.border = border_data
                if col_name in COLS_FECHA:
                    cell.number_format = "yyyy-mm-dd"
                    cell.alignment = align_center
                elif col_name in COLS_HORA:
                    cell.number_format = "hh:mm"
                    cell.alignment = align_center
                elif col_name in COLS_DEC:
                    cell.number_format = "0.00"
                    cell.alignment = align_right
                elif col_name in COLS_INT:
                    cell.number_format = "#,##0"
                    cell.alignment = align_right
                elif col_name == "peso_kg":
                    num = val if isinstance(val, (int, float)) else 0
                    cell.value = num
                    cell.number_format = "#,##0" if float(num).is_integer() else "#,##0.00"
                    cell.alignment = align_right
                else:
                    cell.alignment = align_left

        # Congelar encabezado y activar autofiltro
        last_col = get_column_letter(len(cols))
        last_row = max(1, len(filas) + 1)
        ws.freeze_panes = "A2"
        ws.auto_filter.ref = f"A1:{last_col}{last_row}"

        # Validaciones desplegables nativas en filas 2..201 (sin crear celdas vacías)
        for col_name, formula in VALIDACIONES.get(nombre, {}).items():
            if col_name not in cols:
                continue
            col_letter = get_column_letter(cols.index(col_name) + 1)
            # En openpyxl/OOXML, showDropDown=False ES mostrar la flecha desplegable
            dv = DataValidation(type="list", formula1=formula, allow_blank=True, showDropDown=False)
            dv.showErrorMessage = True
            dv.errorTitle = "Valor no permitido"
            dv.error = "Seleccione una opción de la lista desplegable."
            dv.add(f"{col_letter}2:{col_letter}201")
            ws.add_data_validation(dv)

        # Anchos de columna legibles
        for c_idx, col_name in enumerate(cols, start=1):
            col_letter = get_column_letter(c_idx)
            max_len = max(
                (len(str(ws.cell(row=r, column=c_idx).value or "")) for r in range(1, last_row + 1)),
                default=len(col_name),
            )
            ws.column_dimensions[col_letter].width = min(48, max(13, max_len + 5))

    def pintar_rango(ws, row_idx, c_ini, c_fin, fill, border, font, align):
        for c in range(c_ini, c_fin + 1):
            cell = ws.cell(row=row_idx, column=c)
            cell.fill = fill
            cell.border = border
            cell.font = font
            cell.alignment = align

    def agregar_recuadro(ws, r, titulo, cuerpo, fill, border, font_t, font_b, alto_cuerpo):
        ws.row_dimensions[r].height = 22
        ws.cell(row=r, column=1, value=titulo)
        pintar_rango(ws, r, 1, 6, fill, border, font_t, align_left)
        ws.merge_cells(start_row=r, start_column=1, end_row=r, end_column=6)

        ws.row_dimensions[r + 1].height = alto_cuerpo
        ws.cell(row=r + 1, column=1, value=cuerpo)
        pintar_rango(ws, r + 1, 1, 6, fill, border, font_b, align_left_wrap)
        ws.merge_cells(start_row=r + 1, start_column=1, end_row=r + 1, end_column=6)
        return r + 2

    def hoja_instrucciones():
        ws = wb.create_sheet("Instrucciones")
        ws.sheet_properties.tabColor = TAB_COLORS["Instrucciones"]
        ws.views.sheetView[0].showGridLines = False

        for c_idx, width in enumerate((16, 23, 14, 28, 25, 50), start=1):
            ws.column_dimensions[get_column_letter(c_idx)].width = width

        r = 1
        ws.row_dimensions[r].height = 34
        ws.cell(row=r, column=1, value="GREMTECH · PLANTILLA DE PLANIFICACION DE OBRA")
        pintar_rango(ws, r, 1, 6, fill_banner, border_banner, font_banner, align_left)
        ws.merge_cells(start_row=r, start_column=1, end_row=r, end_column=6)
        r += 1

        ws.row_dimensions[r].height = 30
        ws.cell(
            row=r,
            column=1,
            value="Guía oficial de carga. En las 6 hojas de datos, la fila 1 contiene exactamente los nombres de columna: no la mueva ni inserte banners encima.",
        )
        pintar_rango(ws, r, 1, 6, fill_sub, border_banner, font_sub, align_left_wrap)
        ws.merge_cells(start_row=r, start_column=1, end_row=r, end_column=6)
        r += 1

        ws.row_dimensions[r].height = 24
        ws.cell(row=r, column=1, value="Encabezado carbón (#262626) = columna obligatoria")
        pintar_rango(ws, r, 1, 3, fill_hdr_obl, border_data, font_hdr, align_center)
        ws.merge_cells(start_row=r, start_column=1, end_row=r, end_column=3)
        ws.cell(row=r, column=4, value="Encabezado piedra (#57534E) = columna opcional")
        pintar_rango(ws, r, 4, 6, fill_hdr_opc, border_data, font_hdr, align_center)
        ws.merge_cells(start_row=r, start_column=4, end_row=r, end_column=6)
        r += 1

        ws.row_dimensions[r].height = 10
        r += 1

        guia_hdrs = ["Hoja", "Columna", "Requerida", "Formato", "Ejemplo", "Notas"]
        ws.row_dimensions[r].height = 24
        for c_idx, txt in enumerate(guia_hdrs, start=1):
            c = ws.cell(row=r, column=c_idx, value=txt)
            c.font = font_hdr
            c.fill = fill_hdr_obl
            c.border = border_hdr
            c.alignment = align_hdr
        r += 1

        guia_filas = [
            ("Obra", "id", True, "Identificador único", "OBRA-NUEVA", "Código único de la obra"),
            ("Obra", "nombre", True, "Texto libre", "Edificio 8 pisos, obra gruesa", "Nombre descriptivo de la obra"),
            ("Obra", "fecha", True, "yyyy-mm-dd", FECHA, "Fecha de la jornada en formato ISO"),
            ("Obra", "inicio_jornada", True, "HH:MM", "08:00", "Hora de inicio de la jornada (24h)"),
            ("Obra", "fin_jornada", True, "HH:MM", "18:00", "Hora de término de la jornada (24h)"),
            ("Obra", "colacion_inicio", True, "HH:MM", "13:00", "Hora de inicio de colación (24h)"),
            ("Obra", "colacion_fin", True, "HH:MM", "14:00", "Hora de término de colación (24h)"),
            ("Zonas", "id", True, "Identificador único (ej. Z-A)", "Z-A", "Código único de la zona"),
            ("Zonas", "nombre", True, "Texto libre", "Excavación y fundaciones", "Nombre descriptivo de la zona"),
            ("Zonas", "exterior", True, "sí / no", "sí", "Indica si la zona está expuesta al exterior | Valores: sí, no"),
            ("Zonas", "capacidad_personas", True, "#,##0", "8", "Aforo máximo simultáneo de personas"),
            ("Cuadrillas", "id", True, "Identificador único (ej. C-MOL)", "C-MOL", "Código único de la cuadrilla"),
            ("Cuadrillas", "nombre", True, "Texto libre", "Moldaje", "Nombre de la cuadrilla"),
            ("Cuadrillas", "personas", True, "#,##0", "5", "Cantidad de integrantes de la cuadrilla"),
            ("Cuadrillas", "especialidad", True, "Texto libre", "moldaje", "Especialidad principal de la cuadrilla"),
            ("Cuadrillas", "hora_llegada", True, "HH:MM", "08:00", "Hora de llegada a obra (24h)"),
            ("Maquinas", "id", True, "Identificador único (ej. M-GT)", "M-GT", "Código único de la máquina"),
            ("Maquinas", "tipo", True, "Texto libre", "grua_torre", "Tipo de maquinaria"),
            ("Maquinas", "zona_base", True, "ID en hoja Zonas", "Z-B", "Zona base donde opera la máquina | Desplegable vinculado a =Zonas!$A$2:$A$200"),
            ("Maquinas", "desde", True, "HH:MM", "08:00", "Inicio de disponibilidad (24h)"),
            ("Maquinas", "hasta", True, "HH:MM", "18:00", "Término de disponibilidad (24h)"),
            ("Maquinas", "carga_suspendida", True, "sí / no", "sí", "Indica si realiza izaje con carga suspendida | Valores: sí, no"),
            ("Tareas", "id", True, "Identificador único (ej. T-EXC)", "T-EXC", "Código único de la tarea"),
            ("Tareas", "nombre", True, "Texto libre", "Moldaje de muros piso 3", "Descripción breve de la tarea"),
            ("Tareas", "zona", True, "ID en hoja Zonas", "Z-B", "Zona donde se ejecuta la tarea | Desplegable vinculado a =Zonas!$A$2:$A$200"),
            ("Tareas", "cuadrilla", True, "ID en hoja Cuadrillas", "C-MOL", "Cuadrilla asignada a la tarea | Desplegable vinculado a =Cuadrillas!$A$2:$A$200"),
            ("Tareas", "maquina", False, "ID en hoja Maquinas (opcional)", "M-GT", "Máquina utilizada; dejar vacío si no aplica | Desplegable vinculado a =Maquinas!$A$2:$A$200"),
            ("Tareas", "inicio_plan", True, "HH:MM", "09:00", "Hora planificada de inicio (24h)"),
            ("Tareas", "dur_min_h", True, "0.00", "3.50", "Duración mínima en horas (<= probable)"),
            ("Tareas", "dur_probable_h", True, "0.00", "4.00", "Duración probable en horas"),
            ("Tareas", "dur_max_h", True, "0.00", "5.00", "Duración máxima en horas (>= probable)"),
            ("Tareas", "altura", True, "sí / no", "sí", "Indica si involucra trabajo en altura | Valores: sí, no"),
            ("Tareas", "sol", True, "sí / no", "no", "Indica exposición directa al sol | Valores: sí, no"),
            ("Tareas", "material", False, "Texto libre (opcional)", "moldaje", "Material principal manipulado"),
            ("Tareas", "peso_kg", False, "#,##0", "800", "Peso aproximado de carga en kg (0 si no aplica)"),
            ("Tareas", "depende_de", False, "IDs separados por coma", "T-MOLD-P3, T-DESC-FIERRO", "Tareas predecesoras en hoja Tareas"),
            ("Tareas", "fija", False, "sí / no", "no", "Indica si la hora de inicio no debe moverse | Valores: sí, no"),
            ("Trabajadores", "id", True, "Patrón W-001", "W-001", "Código interno asociado al QR (TRAB:W-001)"),
            ("Trabajadores", "alias", True, "Alias no identificatorio", "Trabajador A", "Nombre interno sin RUT (Ley 19.628)"),
            ("Trabajadores", "rol", True, "Lista desplegable", "constructor", "Rol operativo | Valores: " + ", ".join(ROLES)),
            ("Trabajadores", "cuadrilla", False, "ID en hoja Cuadrillas (opcional)", "C-MOL", "Cuadrilla asignada; vacío para roles transversales | Desplegable vinculado a =Cuadrillas!$A$2:$A$200"),
            ("Trabajadores", "consentimiento", True, "sí / no", "sí", "Indica si firmó consentimiento vigente | Valores: sí, no"),
            ("Trabajadores", "fecha_consentimiento", False, "yyyy-mm-dd", "2026-12-18", "Fecha de firma en formato ISO (opcional)"),
            ("Trabajadores", "alias_alternativos", False, "Separados por '; ' (opcional)", "T-A; Operario 1", "Alias adicionales sin RUT (Ley 19.628)"),
        ]

        for idx, (h_nom, col_nom, req, fmt, eje, nota) in enumerate(guia_filas):
            row_fill = fill_zebra if (idx % 2) == 1 else fill_blanco
            max_lineas = max(
                math.ceil(len(nota) / 46),
                math.ceil(len(fmt) / 24),
                math.ceil(len(eje) / 22),
                1,
            )
            ws.row_dimensions[r].height = 20 if max_lineas == 1 else 15 * max_lineas + 6

            c1 = ws.cell(row=r, column=1, value=h_nom)
            c2 = ws.cell(row=r, column=2, value=col_nom)
            c3 = ws.cell(row=r, column=3, value="Obligatoria" if req else "Opcional")
            c4 = ws.cell(row=r, column=4, value=fmt)
            c5 = ws.cell(row=r, column=5, value=eje)
            c6 = ws.cell(row=r, column=6, value=nota)

            for c in (c1, c2):
                c.font = font_data_bold
                c.fill = row_fill
                c.border = border_data
                c.alignment = align_left
            c3.font = font_badge
            c3.fill = fill_hdr_obl if req else fill_hdr_opc
            c3.border = border_data
            c3.alignment = align_center
            for c in (c4, c5, c6):
                c.font = font_data
                c.fill = row_fill
                c.border = border_data
                c.alignment = align_left_wrap
            r += 1

        ws.row_dimensions[r].height = 10
        r += 1

        r = agregar_recuadro(
            ws,
            r,
            "VALORES VÁLIDOS Y DESPLEGABLES",
            f"• Roles válidos (Trabajadores.rol): {', '.join(ROLES)}.\n"
            "• Valores lógicos (exterior, carga_suspendida, altura, sol, fija, consentimiento): sí / no "
            "(también se aceptan si, true, 1, false, 0).\n"
            "• Duraciones en Tareas: debe cumplirse dur_min_h <= dur_probable_h <= dur_max_h.\n"
            "• Referencias cruzadas: zona/zona_base en Zonas; cuadrilla en Cuadrillas; maquina en Maquinas; "
            "depende_de en Tareas (IDs separados por coma).",
            fill_valida,
            border_valida,
            font_valida_title,
            font_valida_body,
            58,
        )

        ws.row_dimensions[r].height = 8
        r += 1

        r = agregar_recuadro(
            ws,
            r,
            "LEY 19.628 — PROHIBIDO INGRESAR RUT PERSONAL",
            "PROHIBIDO ingresar RUT personal (ej. 12.345.678-9) u otros datos personales identificatorios en "
            "'alias' o 'alias_alternativos' de la hoja Trabajadores. Use códigos internos (W-001) y alias genéricos (Trabajador A).",
            fill_ley,
            border_ley,
            font_ley_title,
            font_ley_body,
            40,
        )

        ws.row_dimensions[r].height = 8
        r += 1

        agregar_recuadro(
            ws,
            r,
            "CONFLICTOS DE HORARIO (ADVERTENCIAS VS ?estricto=true)",
            "Al subir el Excel, las advertencias operacionales (tareas en colación, antes de llegada de cuadrilla, fuera de ventana de máquina, exceso de jornada o consentimiento sin fecha) "
            "se reportan en 'advertencias[]' sin bloquear la carga. Si se envía el parámetro ?estricto=true, la carga se rechaza "
            "con HTTP 400 cuando existan advertencias o errores.",
            fill_sub,
            border_banner,
            font_warn_title,
            font_sub,
            42,
        )

    hoja("Obra", [{"id": OBRA["id"], "nombre": OBRA["nombre"], "fecha": FECHA, "inicio_jornada": "08:00",
                   "fin_jornada": "18:00", "colacion_inicio": "13:00", "colacion_fin": "14:00"}],
         ["id", "nombre", "fecha", "inicio_jornada", "fin_jornada", "colacion_inicio", "colacion_fin"])
    hoja("Zonas", ZONAS, ["id", "nombre", "exterior", "capacidad_personas"])
    hoja("Cuadrillas", CUADRILLAS, ["id", "nombre", "personas", "especialidad", "hora_llegada"])
    hoja("Maquinas", MAQUINAS, ["id", "tipo", "zona_base", "desde", "hasta", "carga_suspendida"])
    hoja("Tareas", TAREAS, ["id", "nombre", "zona", "cuadrilla", "maquina", "inicio_plan", "dur_min_h",
                            "dur_probable_h", "dur_max_h", "altura", "sol", "material", "peso_kg", "depende_de", "fija"])
    hoja("Trabajadores", TRABAJADORES, ["id", "alias", "rol", "cuadrilla", "consentimiento",
                                        "fecha_consentimiento", "alias_alternativos"])
    hoja_instrucciones()
    wb.save(DOCS / "obra_ejemplo.xlsx")


def main():
    EJ.mkdir(exist_ok=True)
    excel()
    guardar("plan.json", PLAN)
    guardar("observado.json", OBSERVADO)

    guardar("observacion.json", {
        "tipo": "observacion", "ts": f"{FECHA}T11:42:05.120{TZ}", "camara": "cam-01", "fuente": "webcam", "zona": "Z-B", "fps": 14.8,
        "personas": [
            {"track": 7, "trabajador": "W-001", "rol": "constructor", "consentimiento": True, "casco": True,
             "color_casco": "blanco", "chaleco": True, "cerca_de": ["escalera"]},
            {"track": 9, "trabajador": None, "rol": None, "consentimiento": False, "casco": False,
             "color_casco": None, "chaleco": False, "cerca_de": ["silla"]}],
        "peligros": [{"codigo": "silla", "fuente": "detector"}, {"codigo": "escalera", "fuente": "detector"}],
        "ambiente": {"temperatura_c": 29.5, "humedad": 38, "fuente": "pronostico"}})

    guardar("ws_alerta.json", {
        "tipo": "alerta", "id": "A-0001", "codigo": "PERSONA_NO_IDENTIFICADA", "zona": "Z-B", "severidad": "alta",
        "track": 9, "mensaje": "Persona no identificada en Zona B",
        "destinatarios": ["supervisor", "portador"], "ts": f"{FECHA}T11:42:05.400{TZ}"})

    sim_peticion = {"plan": PLAN, "observado": OBSERVADO, "clima": CLIMA, "n_sim": 5000, "semilla": 42}
    guardar("simular_peticion.json", sim_peticion)
    sim = simular(PLAN, OBSERVADO)
    guardar("simular_respuesta.json", sim)

    antes = celda(PLAN, "Z-B", 11, [])[0]
    despues = celda(PLAN, "Z-B", 11, OBSERVADO)[0]
    guardar("ws_riesgo.json", {"tipo": "riesgo", "ts": f"{FECHA}T11:42:07.000{TZ}", "motivo": "observacion",
                               "antes": [antes], "despues": [despues]})

    guardar("optimizar_peticion.json", {"plan": PLAN, "observado": OBSERVADO, "clima": CLIMA, "atraso_max_h": 0.5,
                                        "n_sim": 2000, "semilla": 42})
    opt = optimizar(PLAN, OBSERVADO, atraso_max_h=0.5)
    guardar("optimizar_respuesta.json", opt)

    guardar("salud.json", {"estado": "ok", "modo": "ejemplo", "version": "0.1.1", "ultima_simulacion_ms": None})

    rec = next(e for e in opt["escenarios"] if e["id"] == opt["recomendado"])
    guardar("recomendacion.json", {
        "id": "R-0001", "estado": "borrador", "creada": f"{FECHA}T11:45:00.000{TZ}", "origen": "boton",
        "escenario": rec,
        "resumen": f"{rec['nombre']}: el riesgo de la jornada baja {rec['reduccion_pct']}% con {rec['atraso_h']} h de atraso.",
        "explicacion": "Texto de ejemplo. El agente lo escribe con los números del motor y cita la normativa con buscar_normativa.",
        "citas": [{"fuente": "DS 594", "referencia": "por completar con buscar_normativa", "fragmento": None}],
        "instrucciones": [i | {"estado": "borrador"} for i in INSTRUCCIONES],
        "modelo": "claude-sonnet-5-5", "costo_usd": 0.07, "es_ejemplo": True})
    guardar("decision_peticion.json", {"decision": "rechazada", "motivo": "La grúa torre no está disponible a las 08:00",
                                       "usuario": "jefe_obra"})
    guardar("trabajador_peticion.json", {"id": "W-001", "alias": "Trabajador A", "rol": "constructor", "cuadrilla": "C-MOL"})
    guardar("consentimiento_peticion.json", {"firmado_por": "Trabajador A", "fecha": "2026-12-18",
                                             "alcance": "Demo Hack CChC 2026, sin grabación de video"})
    guardar("consentimientos_vigentes.json", {"ts": f"{FECHA}T11:42:00.000{TZ}",
                                              "codigos": [f"TRAB:{t['id']}" for t in TRABAJADORES if t["consentimiento"]]})

    # ---- conexión entre agentes: general (planifica) <-> terreno (ve y avisa)
    guardar("recomendacion_peticion.json", {"origen": "escalamiento", "alerta_id": "A-0001"})
    guardar("ws_instruccion.json", {"tipo": "instruccion", **INSTRUCCIONES[0], "estado": "enviada",
                                    "ts": f"{FECHA}T11:47:30.000{TZ}"})
    guardar("instruccion_acuse.json", {"estado": "recibida", "camara": "cam-01", "ts": f"{FECHA}T11:47:31.200{TZ}"})
    guardar("restricciones_vigentes.json", {"ts": f"{FECHA}T11:48:00.000{TZ}", "restricciones": [
        {k: i[k] for k in ("id", "zona", "desde", "hasta", "roles_permitidos", "motivo", "origen")} | {"id": i["id"].replace("I-", "RZ-")}
        for i in INSTRUCCIONES]})
    guardar("ws_alerta_restringida.json", {
        "tipo": "alerta", "id": "A-0002", "codigo": "ZONA_RESTRINGIDA", "zona": "Z-B", "severidad": "alta",
        "track": 7, "trabajador": "W-001", "rol": "constructor",
        "mensaje": "Constructor en Zona B durante el izaje: solo operador, prevencionista y supervisor",
        "destinatarios": ["supervisor", "portador"], "ts": f"{FECHA}T11:49:02.000{TZ}"})

    # ---- v1.4 (propuesta): EPP por rol, vista de arriba, inspección, agentes y planos
    guardar("observacion_epp.json", {
        "tipo": "observacion", "ts": f"{FECHA}T11:52:10.300{TZ}", "camara": "cam-01", "fuente": "webcam", "zona": "Z-C", "fps": 7.6,
        "personas": [
            {"track": 12, "trabajador": "W-002", "rol": "soldador", "consentimiento": True, "casco": True,
             "color_casco": None, "chaleco": True, "cerca_de": [],
             "epp": {"casco": True, "chaleco": True, "guantes": False, "lentes": None, "calzado": True}},
            {"track": 14, "trabajador": None, "rol": None, "consentimiento": False, "casco": False,
             "color_casco": None, "chaleco": True, "cerca_de": [],
             "epp": {"casco": False, "chaleco": True, "guantes": None, "lentes": None, "calzado": None}}],
        "peligros": [], "ambiente": None})
    guardar("area.json", {
        "tipo": "area", "ts": f"{FECHA}T11:50:00.000{TZ}", "camara": "cam-area", "fuente": "area", "fps": 9.5,
        "zonas": [
            {"zona": "Z-A", "personas": 3, "maquinaria": {"excavadora": 1}, "peligros": [],
             "altura_persona_px": 64, "detalle_suficiente": True},
            {"zona": "Z-C", "personas": 4, "maquinaria": {"montacargas": 1}, "peligros": ["material_desordenado"],
             "altura_persona_px": 21, "detalle_suficiente": False}]})
    guardar("ws_instruccion_inspeccionar.json", {
        "tipo": "instruccion", "id": "I-0003", "recomendacion_id": None, "accion": "inspeccionar", "zona": "Z-C",
        "motivo": "4 personas y un montacargas en Z-C; desde arriba no se distingue el EPP",
        "prioridad": "alta", "origen": "agente_area", "destinatarios": ["portador"],
        "mensaje_voz": "Inspección en zona C: revisar el equipo de protección.",
        "estado": "enviada", "ts": f"{FECHA}T11:50:40.000{TZ}"})
    guardar("instruccion_acuse_hallazgos.json", {
        "estado": "cumplida", "camara": "cam-01", "ts": f"{FECHA}T11:53:05.000{TZ}", "hallazgos": ["A-0004"]})
    guardar("ws_alerta_epp.json", {
        "tipo": "alerta", "id": "A-0004", "codigo": "EPP_FALTANTE", "zona": "Z-C", "severidad": "media",
        "track": 12, "trabajador": "W-002", "rol": "soldador", "faltantes": ["guantes"],
        "mensaje": "Soldador sin guantes en Acopio y patio de maniobras",
        "destinatarios": ["supervisor", "prevencionista", "portador"], "ts": f"{FECHA}T11:52:10.600{TZ}"})
    guardar("ws_agente.json", {
        "tipo": "agente", "id": "M-0002", "ts": f"{FECHA}T11:50:40.100{TZ}", "de": "area", "para": "terreno",
        "accion": "pide_inspeccion", "zona": "Z-C",
        "texto": "Veo 4 personas y un montacargas en Z-C, pero desde arriba no distingo su EPP. Pido inspección en terreno.",
        "refs": {"instruccion_id": "I-0003", "alerta_id": None, "recomendacion_id": None},
        "modelo": "plantilla", "es_ejemplo": True})
    guardar("epp_por_rol.json", {
        "aviso": "Criterio del equipo: el DS 594 (art. 53) obliga a entregar EPP, pero no lo detalla por rol. Validar con el mentor.",
        "tipo": "criterio",
        "base": ["casco", "chaleco", "calzado"],
        "por_rol": {"constructor": ["casco", "chaleco", "calzado"],
                    "soldador": ["casco", "chaleco", "calzado", "guantes", "lentes"],
                    "operador_maquinaria": ["casco", "chaleco", "calzado"],
                    "ingeniero": ["casco", "chaleco", "calzado"],
                    "prevencionista": ["casco", "chaleco", "calzado"],
                    "supervisor": ["casco", "chaleco", "calzado"]},
        "sin_rol": ["casco", "chaleco", "calzado"]})
    guardar("plano_respuesta.json", {
        "id": "PL-0001", "estado": "borrador", "archivo": "plano_demo.pdf", "paginas": 1,
        "zonas_propuestas": [
            {"id": "Z-A", "nombre": "Excavación y fundaciones", "piso": 0, "superficie_m2": 420, "exterior": True,
             "capacidad_sugerida": None, "confianza": "media", "fuente": "plano"},
            {"id": "Z-C", "nombre": "Acopio y patio de maniobras", "piso": 0, "superficie_m2": 180, "exterior": True,
             "capacidad_sugerida": None, "confianza": "alta", "fuente": "plano"}],
        "advertencias": ["La capacidad de personas no sale del plano: la completa la oficina técnica"],
        "modelo": "claude-sonnet-5-5", "costo_usd": 0.02, "es_ejemplo": True})
    guardar("plano_confirmar.json", {
        "zonas": [{"id": "Z-A", "nombre": "Excavación y fundaciones", "exterior": True, "capacidad_personas": 8},
                  {"id": "Z-C", "nombre": "Acopio y patio de maniobras", "exterior": True, "capacidad_personas": 6}],
        "confirmado_por": "oficina_tecnica"})

    top = sorted(sim["celdas"], key=lambda c: -c["prob"])[:5]
    print("Celdas de mayor riesgo:", [(c["zona"], c["hora"], c["indice"]) for c in top])
    print("Escenarios:", [(e["id"], e["reduccion_pct"], e["atraso_h"], e["no_dominado"]) for e in opt["escenarios"]])
    print("Recomendado:", opt["recomendado"])


if __name__ == "__main__":
    main()
