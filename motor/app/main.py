"""API del motor de riesgo.

MOTOR_MODO=ejemplo (por defecto): valida la petición contra el contrato y devuelve
las respuestas de docs/ejemplos/. MOTOR_MODO=real: usa simulador.py. La forma de la
respuesta es la misma en los dos modos.

POST /buscar_normativa: RAG documental opcional (app/rag). Si no hay embeddings, base o
índice, responde 503 y quien llama (el backend) usa su búsqueda por palabras.
POST /plan_accion: sobre la misma búsqueda, las medidas que la normativa exige para un riesgo.
"""
import json
import os
import time
from pathlib import Path

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

from . import fuentes, optimizador, simulador
from .modelos import OptimizarPeticion, SimularPeticion

VERSION = "0.1.1"
MODO = os.getenv("MOTOR_MODO", "ejemplo")
EJEMPLOS = Path(os.getenv("EJEMPLOS_DIR", Path(__file__).resolve().parents[2] / "docs" / "ejemplos"))

app = FastAPI(title="Motor de riesgo Gremtech", version=VERSION)
_ultima_ms: float | None = None
_rag_service = None
_rag_base_lista = False


class BuscarNormativaPeticion(BaseModel):
    consulta: str = Field(min_length=1, max_length=2000)
    limite: int = Field(default=5, ge=1, le=20)
    tematica: str | None = None
    tipo_documento: str | None = None


def _get_rag_service():
    """Se crea al primer uso: sin RAG configurado el motor arranca igual y no carga nada."""
    global _rag_service
    if _rag_service is None:
        from .rag.service import RagService
        _rag_service = RagService()
    return _rag_service


def _ejemplo(nombre: str) -> dict:
    return json.loads((EJEMPLOS / nombre).read_text(encoding="utf-8"))


@app.get("/salud")
def salud() -> dict:
    return {"estado": "ok", "modo": MODO, "version": VERSION, "ultima_simulacion_ms": _ultima_ms}


@app.get("/fuentes")
def obtener_fuentes() -> dict:
    """De dónde sale cada parámetro del modelo, con citas listas para el agente. Igual en los dos modos."""
    return fuentes.catalogo()


@app.post("/simular")
def simular(peticion: SimularPeticion) -> dict:
    global _ultima_ms
    t0 = time.perf_counter()
    if MODO == "real":
        respuesta = simulador.simular(peticion)
    else:
        respuesta = _ejemplo("simular_respuesta.json")
        respuesta.update(n_sim=peticion.n_sim, semilla=peticion.semilla)
    _ultima_ms = round((time.perf_counter() - t0) * 1000, 1)
    respuesta["duracion_ms"] = _ultima_ms
    return respuesta


@app.post("/optimizar")
def optimizar(peticion: OptimizarPeticion) -> dict:
    global _ultima_ms
    t0 = time.perf_counter()
    if MODO == "real":
        respuesta = optimizador.optimizar(peticion)
    else:
        respuesta = _ejemplo("optimizar_respuesta.json")
        respuesta.update(n_sim=peticion.n_sim, semilla=peticion.semilla, atraso_max_h=peticion.atraso_max_h)
    respuesta["duracion_ms"] = round((time.perf_counter() - t0) * 1000, 1)
    return respuesta


class PlanAccionPeticion(BaseModel):
    consulta: str = Field(min_length=1, max_length=2000)
    limite: int = Field(default=5, ge=1, le=10)


@app.post("/plan_accion")
def plan_accion(peticion: PlanAccionPeticion) -> dict:
    """Medidas que exige la normativa para un riesgo (app/rag/plan.py). Mismos errores que /buscar_normativa."""
    global _rag_base_lista
    from .rag.plan import plan_desde_busqueda
    try:
        rag = _get_rag_service()
        if not _rag_base_lista:
            rag.inicializar_base()
            _rag_base_lista = True
        # Se buscan más fragmentos que medidas: no todos traen una obligación.
        busqueda = rag.buscar(consulta=peticion.consulta, limite=min(20, peticion.limite * 3))
        return plan_desde_busqueda(busqueda, peticion.limite)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc))
    except (FileNotFoundError, RuntimeError, ImportError) as exc:
        raise HTTPException(status_code=503, detail=f"RAG no disponible: {exc}")
    except Exception as exc:
        raise HTTPException(status_code=503, detail=f"No se pudo consultar el RAG: {exc}")


@app.post("/buscar_normativa")
def buscar_normativa(peticion: BuscarNormativaPeticion) -> dict:
    global _rag_base_lista
    try:
        rag = _get_rag_service()
        if not _rag_base_lista:
            rag.inicializar_base()
            _rag_base_lista = True
        return rag.buscar(
            consulta=peticion.consulta,
            limite=peticion.limite,
            tematica=peticion.tematica,
            tipo_documento=peticion.tipo_documento,
        )
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc))
    except (FileNotFoundError, RuntimeError, ImportError) as exc:
        raise HTTPException(status_code=503, detail=f"RAG no disponible: {exc}")
    except Exception as exc:
        raise HTTPException(status_code=503, detail=f"No se pudo consultar el RAG: {exc}")
