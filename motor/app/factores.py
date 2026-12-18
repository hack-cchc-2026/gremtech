"""Factores del modelo de riesgo. PROVISIONALES hasta validarlos con el mentor sectorial.

lambda_k(zona, hora) = personas * LAMBDA0[k] * producto de F[f] para cada factor f activo que afecta a k
P(al menos un incidente) = 1 - exp(-suma de lambda)
"""
import math

# Tasa base por persona-hora, por tipo de incidente
LAMBDA0 = {"caida": 6e-6, "golpe": 8e-6}

# Multiplicadores y a qué tipo de incidente afecta cada uno
F = {
    "altura": 3.0,          # tarea en altura o escalera a la vista
    "maquina_carga": 2.5,   # máquina o carga con otra cuadrilla en la zona; silla en la demo
    "cercania": 2.0,        # persona cerca de un peligro
    "no_identificada": 1.5, # persona sin QR en la zona
    "sin_epp": 1.5,         # sin casco o sin chaleco
    "calor_28": 1.2,        # TGBH >= 28
    "calor_30": 1.4,        # TGBH >= 30
    "fatiga": 1.2,          # 6 h o más desde la llegada
    "hacinamiento": 1.3,    # más personas que la capacidad de la zona
    "desorden": 1.5,        # material desordenado en el paso (tropiezos)
}
AFECTA = {
    "altura": ["caida"], "maquina_carga": ["golpe"], "cercania": ["caida", "golpe"],
    "no_identificada": ["caida", "golpe"], "sin_epp": ["golpe"], "calor_28": ["caida", "golpe"],
    "calor_30": ["caida", "golpe"], "fatiga": ["caida", "golpe"], "hacinamiento": ["golpe"],
    "desorden": ["caida"],
}

# Qué factor activa cada código de peligro observado (ver docs/contrato.md, "Objetos de la demo")
PELIGRO_A_FACTOR = {
    "escalera": "altura", "PELIGRO:CAIDA": "altura",
    "silla": "maquina_carga", "PELIGRO:CARGA": "maquina_carga",
    "material_desordenado": "desorden", "PELIGRO:DESORDEN": "desorden",
}

HORAS = list(range(8, 18))  # bloques HH:00-HH:59
COLACION = 13               # riesgo cero


def tgbh(temperatura_c: float, humedad: float) -> float:
    """Índice de calor TGBH aproximado a la sombra (fórmula del plan)."""
    e = humedad / 100 * 6.105 * math.exp(17.27 * temperatura_c / (237.7 + temperatura_c))
    return 0.567 * temperatura_c + 0.393 * e + 3.94


def factor_calor(temperatura_c: float, humedad: float) -> str | None:
    w = tgbh(temperatura_c, humedad)
    return "calor_30" if w >= 30 else "calor_28" if w >= 28 else None


# Perfil típico de un día de verano en Santiago, por si la petición no trae clima.
PERFIL_CLIMA = {
    8: (18, 55), 9: (20, 50), 10: (23, 46), 11: (25, 43), 12: (28, 40),
    13: (30, 38), 14: (33, 35), 15: (34, 33), 16: (33, 33), 17: (30, 35),
}  # hora: (temperatura_c, humedad)
