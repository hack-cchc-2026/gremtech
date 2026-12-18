"""Simulador Monte Carlo y optimizador reales.

Se activan con MOTOR_MODO=real. Deben devolver exactamente la forma de
docs/ejemplos/simular_respuesta.json y optimizar_respuesta.json (las pruebas lo revisan).

Plan sugerido:
1. Por cada simulación (n_sim, numpy con la semilla):
   - Sortear la duración de cada tarea con triangular(dur_min_h, dur_probable_h, dur_max_h).
   - Ordenar respetando depende_de y colación; tareas fija=True no se mueven.
   - Por zona y hora: personas, factores activos (factores.py) y lambda.
   - Sortear incidentes con Poisson(lambda) por celda.
2. Agregar: prob por celda (fracción de días con incidente) e IC95, prob de la jornada,
   P50 y P90 de la hora de término, aportes por factor, convergencia.
3. Optimizar: escenarios candidatos (mover_hora, cambiar_zona), simular cada uno con
   números aleatorios comunes (misma semilla), frente de Pareto riesgo vs atraso,
   recomendado = menor riesgo con atraso <= atraso_max_h.
"""
from .modelos import OptimizarPeticion, SimularPeticion


def simular(peticion: SimularPeticion) -> dict:
    raise NotImplementedError("Simulador real pendiente: usa MOTOR_MODO=ejemplo mientras tanto")


def optimizar(peticion: OptimizarPeticion) -> dict:
    raise NotImplementedError("Optimizador real pendiente: usa MOTOR_MODO=ejemplo mientras tanto")
