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
from openpyxl.styles import Font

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
    wb = Workbook()
    wb.remove(wb.active)
    sino = lambda v: "sí" if v is True else "no" if v is False else v

    def hoja(nombre, filas, cols):
        ws = wb.create_sheet(nombre)
        ws.append(cols)
        for c in ws[1]:
            c.font = Font(bold=True)
        for f in filas:
            ws.append([", ".join(f[c]) if isinstance(f.get(c), list) else sino(f.get(c)) for c in cols])
        for col in ws.columns:
            ws.column_dimensions[col[0].column_letter].width = max(12, max(len(str(c.value or "")) for c in col) + 2)

    hoja("Obra", [{"id": OBRA["id"], "nombre": OBRA["nombre"], "fecha": FECHA, "inicio_jornada": "08:00",
                   "fin_jornada": "18:00", "colacion_inicio": "13:00", "colacion_fin": "14:00"}],
         ["id", "nombre", "fecha", "inicio_jornada", "fin_jornada", "colacion_inicio", "colacion_fin"])
    hoja("Zonas", ZONAS, ["id", "nombre", "exterior", "capacidad_personas"])
    hoja("Cuadrillas", CUADRILLAS, ["id", "nombre", "personas", "especialidad", "hora_llegada"])
    hoja("Maquinas", MAQUINAS, ["id", "tipo", "zona_base", "desde", "hasta", "carga_suspendida"])
    hoja("Tareas", TAREAS, ["id", "nombre", "zona", "cuadrilla", "maquina", "inicio_plan", "dur_min_h",
                            "dur_probable_h", "dur_max_h", "altura", "sol", "material", "peso_kg", "depende_de", "fija"])
    hoja("Trabajadores", TRABAJADORES, ["id", "alias", "rol", "cuadrilla", "consentimiento", "fecha_consentimiento"])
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

    top = sorted(sim["celdas"], key=lambda c: -c["prob"])[:5]
    print("Celdas de mayor riesgo:", [(c["zona"], c["hora"], c["indice"]) for c in top])
    print("Escenarios:", [(e["id"], e["reduccion_pct"], e["atraso_h"], e["no_dominado"]) for e in opt["escenarios"]])
    print("Recomendado:", opt["recomendado"])


if __name__ == "__main__":
    main()
