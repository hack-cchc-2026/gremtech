"""Catálogo de fuentes del modelo de riesgo, listo para que el agente las cite (GET /fuentes).

Cada parámetro del motor sale con su valor actual (leído de factores.py, así no se desfasa),
su tipo de fuente y una `cita` con la forma de `citas[]` de la recomendación
(`fuente`, `referencia`, `fragmento`). El `fragmento` es una frase autocontenida: sirve tal cual
para indexar en el RAG o para citar.

Regla para el agente: lo marcado `criterio` NO tiene fuente; debe decirlo así y nunca presentarlo
como dato. Se defiende el riesgo relativo (orden de celdas y reducción entre planes), no la
probabilidad absoluta.

Regenerar el ejemplo:  python -m app.fuentes   (desde motor/)
"""
import json
import sys
from pathlib import Path

from . import factores as fx

NOMBRES = {
    "LAMBDA0": "Tasa base de accidentes",
    "altura": "Trabajo en altura",
    "maquina_carga": "Máquina o carga con otra cuadrilla en la zona",
    "cercania": "Persona cerca de un peligro",
    "no_identificada": "Persona sin QR (no identificada)",
    "sin_epp": "Sin casco o sin chaleco",
    "hacinamiento": "Más personas que la capacidad de la zona",
    "desorden": "Material desordenado en el paso",
    "calor": "Calor",
    "fatiga": "Fatiga por horas trabajadas",
}

# De dónde sale cada cifra, en corto (campo `fuente` de la cita); lo sin fuente no inventa una.
ORIGEN = {
    "LAMBDA0": "SUSESO, Informe Anual SST 2024 y 2022",
    "calor": "Revisión paraguas 2026 (PMC12779733); CDC stacks 83677",
    "fatiga": "Folkard y Lombardi 2006 (NIOSH)",
    "PERFIL_CLIMA": "Open-Meteo",
}
SIN_FUENTE = "Criterio del equipo (sin fuente)"
TILDES = {"caida": "caída", "golpe": "golpe"}

SUPUESTOS = [
    "2.000 horas trabajadas al año por persona (jornada de 42 h semanales, Ley 21.561, unas 47 semanas).",
    "Las cuotas de caídas (26 %) y golpes (16 %) son de todos los sectores (SUSESO 2022) y se aplican a construcción.",
    "El calor se cuenta desde 20 °C (supuesto por validar).",
    "La tasa base es el promedio del sector: sirve para comparar planes, no como cifra absoluta.",
]


def _valor(id_):
    if id_ == "LAMBDA0":
        return dict(fx.LAMBDA0), "incidentes por hora-persona"
    if id_ == "calor":
        return fx.PENDIENTE["calor"], f"aumento relativo por °C sobre {fx.TEMPERATURA_REFERENCIA:g} °C"
    if id_ == "fatiga":
        return fx.PENDIENTE["fatiga"], "k del crecimiento exponencial desde la 8.ª hora trabajada"
    return fx.F[id_], "multiplicador del riesgo"


def _frase(id_, valor, tipo, detalle, afecta):
    nombre = NOMBRES[id_]
    if id_ == "LAMBDA0":
        v = f"{valor['caida']:.1e} caídas y {valor['golpe']:.1e} golpes por hora-persona"
    elif id_ == "calor":
        v = f"+{valor * 100:g} % de riesgo por cada °C sobre {fx.TEMPERATURA_REFERENCIA:g} °C"
    elif id_ == "fatiga":
        v = f"riesgo plano hasta la 8.ª hora trabajada y luego exponencial (k = {valor})"
    else:
        v = f"multiplica x{valor:g} el riesgo de {' y '.join(TILDES.get(a, a) for a in afecta)}"
    if tipo == "criterio":
        return (f"{nombre}: {v}. Es un criterio del equipo, sin fuente: se valida con el mentor sectorial. "
                f"{detalle}.")
    return f"{nombre}: {v}. Fuente ({tipo}): {detalle}."


def catalogo() -> dict:
    parametros = []
    for id_ in ["LAMBDA0", *fx.F, *fx.PENDIENTE]:
        tipo, detalle = fx.FUENTES[id_]
        valor, unidad = _valor(id_)
        afecta = ["caida", "golpe"] if id_ == "LAMBDA0" else list(fx.AFECTA[id_])
        con_fuente = tipo != "criterio"
        parametros.append({
            "id": id_, "nombre": NOMBRES[id_], "valor": valor, "unidad": unidad, "afecta": afecta,
            "tipo": tipo, "con_fuente": con_fuente, "fuente": detalle,
            "cita": {"fuente": ORIGEN.get(id_, SIN_FUENTE), "referencia": f"parámetro {id_} ({tipo})",
                     "fragmento": _frase(id_, valor, tipo, detalle, afecta)},
        })

    tipo, detalle = fx.FUENTES["PERFIL_CLIMA"]
    perfil = {str(h): {"temperatura_c": t, "humedad": hum} for h, (t, hum) in fx.PERFIL_CLIMA.items()}
    clima = {"id": "PERFIL_CLIMA", "nombre": "Clima por hora si la petición no trae pronóstico", "valor": perfil,
             "tipo": tipo, "con_fuente": True, "fuente": detalle,
             "cita": {"fuente": ORIGEN["PERFIL_CLIMA"], "referencia": "parámetro PERFIL_CLIMA (dato)",
                      "fragmento": f"Clima de respaldo: {detalle}. Se usa solo si la petición no trae clima."}}

    sin = [p["id"] for p in parametros if not p["con_fuente"]]
    return {
        "resumen": {"parametros": len(parametros), "con_fuente": len(parametros) - len(sin),
                    "criterio": len(sin), "ids_criterio": sin},
        "aviso": ("Se defiende el riesgo relativo (orden de las celdas y reducción entre planes), no la "
                  "probabilidad absoluta. Los parámetros de tipo `criterio` no tienen fuente: decirlo así."),
        "supuestos": SUPUESTOS,
        "parametros": parametros,
        "datos": [clima],
    }


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    destino = Path(__file__).resolve().parents[2] / "docs" / "ejemplos" / "fuentes.json"
    destino.write_text(json.dumps(catalogo(), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("escrito", destino)
