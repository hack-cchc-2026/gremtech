"""Parámetros del modelo de riesgo, cada uno con su fuente.

lambda_k(zona, hora) = personas x LAMBDA0[k] x producto de los multiplicadores activos que afectan a k
P(al menos un incidente) = 1 - exp(-suma de lambda)

Tipos de fuente (ver FUENTES al final):
- oficial:    estadística o norma chilena publicada.
- literatura: estudio científico publicado.
- ajuste:     cálculo nuestro a partir de cifras publicadas (se explica cómo).
- dato:       medición o pronóstico real.
- criterio:   sin fuente todavía; valor provisional para validar con el mentor sectorial.
"""
import math

# --- Tasa base -------------------------------------------------------------------------
# Construcción 2024: 2,8 accidentes del trabajo por 100 personas protegidas al año
# (SUSESO, Informe Anual SST 2024, p. 18). Supuesto: 2.000 horas trabajadas al año
# (jornada de 42 h semanales, Ley 21.561, por unas 47 semanas).
TASA_CONSTRUCCION_ANUAL = 0.028
HORAS_ANUALES = 2000
# Forma del accidente, todos los sectores, 2022 (SUSESO): caída de personas 26%,
# golpes con o por objetos 16%.
CUOTA = {"caida": 0.26, "golpe": 0.16}
LAMBDA0 = {k: TASA_CONSTRUCCION_ANUAL / HORAS_ANUALES * c for k, c in CUOTA.items()}
# = 3,6e-6 caídas y 2,2e-6 golpes por hora-persona. Es el promedio del sector, así que
# como base "sin agravantes" es una cota alta: sirve para comparar, no como cifra absoluta.

# --- Multiplicadores fijos (riesgo relativo) ----------------------------------------------
F = {
    "altura": 3.0,          # tarea en altura o escalera a la vista
    "maquina_carga": 2.5,   # máquina o carga con otra cuadrilla en la zona; silla en la demo
    "cercania": 2.0,        # persona cerca de un peligro
    "no_identificada": 1.5, # persona sin QR en la zona
    "sin_epp": 1.5,         # sin casco o sin chaleco
    "hacinamiento": 1.3,    # más personas que la capacidad de la zona
    "desorden": 1.5,        # material desordenado en el paso (tropiezos)
}

# --- Multiplicadores que dependen de la hora o del clima ---------------------------------
PENDIENTE = {
    # Calor: +1% de riesgo de lesión por cada °C (revisión paraguas 2026, ver FUENTES).
    "calor": 0.01,
    # Fatiga: riesgo plano hasta la 8.ª hora trabajada y luego exponencial
    # (Folkard y Lombardi 2006). k = 0,23 reproduce sus cifras: turno de 12 h +27,5%
    # frente a uno de 8 h, y 12.ª hora más del doble.
    "fatiga": 0.23,
}
TEMPERATURA_REFERENCIA = 20.0  # °C desde donde se cuenta el calor (supuesto: validar)

AFECTA = {
    "altura": ["caida"], "maquina_carga": ["golpe"], "cercania": ["caida", "golpe"],
    "no_identificada": ["caida", "golpe"], "sin_epp": ["golpe"], "hacinamiento": ["golpe"],
    "desorden": ["caida"], "calor": ["caida", "golpe"], "fatiga": ["caida", "golpe"],
}

# Qué factor activa cada código de peligro observado (ver docs/contrato.md, "Objetos de la demo")
PELIGRO_A_FACTOR = {
    "escalera": "altura", "PELIGRO:CAIDA": "altura",
    "silla": "maquina_carga", "PELIGRO:CARGA": "maquina_carga",
    "material_desordenado": "desorden", "PELIGRO:DESORDEN": "desorden",
}

HORAS = list(range(8, 18))  # bloques HH:00-HH:59
COLACION = 13               # riesgo cero


def multiplicador_calor(temperatura_c: float, pendiente: float = PENDIENTE["calor"]) -> float:
    return 1 + pendiente * max(0.0, temperatura_c - TEMPERATURA_REFERENCIA)


def multiplicador_fatiga(hora_trabajada: int, k: float = PENDIENTE["fatiga"]) -> float:
    """hora_trabajada: 1 = primera hora del turno (sin contar colación)."""
    return 1.0 if hora_trabajada <= 8 else math.exp(k * (hora_trabajada - 8))


def tgbh(temperatura_c: float, humedad: float) -> float:
    """TGBH aproximado a la sombra con temperatura y humedad (aproximación del Bureau of
    Meteorology de Australia). El DS 594 (art. 96) define el TGBH con termómetro de globo
    y bulbo húmedo: esto es solo una estimación para alertar, no una medición legal."""
    e = humedad / 100 * 6.105 * math.exp(17.27 * temperatura_c / (237.7 + temperatura_c))
    return 0.567 * temperatura_c + 0.393 * e + 3.94


# Pronóstico real de Open-Meteo para Las Condes (-33,41; -70,57), sábado 19-12-2026,
# consultado el 18-12-2026. Se usa solo si la petición no trae clima.
PERFIL_CLIMA = {
    8: (17.0, 59), 9: (19.2, 49), 10: (21.8, 43), 11: (23.5, 41), 12: (25.6, 35),
    13: (26.9, 32), 14: (27.0, 31), 15: (27.2, 31), 16: (27.0, 32), 17: (26.7, 33),
}  # hora: (temperatura_c, humedad)

FUENTES = {
    "LAMBDA0": ("ajuste", "SUSESO, Informe Anual de Seguridad y Salud en el Trabajo 2024, p. 18: "
                "construcción 2,8 accidentes por 100 trabajadores (2024); cuotas de caídas 26% y golpes "
                "16% de SUSESO 2022, todos los sectores; 2.000 h/año supuestas"),
    "altura": ("criterio", "Caída de altura es la primera causa de accidentes graves y fatales en "
               "construcción (SUSESO), pero falta un riesgo relativo por hora expuesta"),
    "maquina_carga": ("criterio", "Golpeado por es la segunda forma de accidente grave (SUSESO 2019); "
                      "falta riesgo relativo"),
    "cercania": ("criterio", "Sin fuente"),
    "no_identificada": ("criterio", "Sin fuente: proxy de persona sin inducción"),
    "sin_epp": ("criterio", "El casco reduce sobre todo la gravedad, no la frecuencia; se usa como "
                "proxy de cultura de seguridad"),
    "hacinamiento": ("criterio", "Sin fuente"),
    "desorden": ("criterio", "Sin fuente"),
    "calor": ("literatura", "Revisión paraguas 2026 (PMC12779733): ~1% más lesiones por °C; en obreros "
              "de construcción al aire libre, ~0,5% por °C de humidex (CDC stacks 83677)"),
    "fatiga": ("ajuste", "Folkard y Lombardi 2006: turno de 10 h +13%, de 12 h +27,5% frente a 8 h; "
               "riesgo de la 12.ª hora más del doble (NIOSH)"),
    "PERFIL_CLIMA": ("dato", "Open-Meteo, pronóstico horario Las Condes 19-12-2026"),
}
