"""Modelos de entrada del motor: son el contrato de docs/contrato.md en código.

Si una petición no cumple el contrato, FastAPI responde 422 con el campo que falla.
"""
from typing import Annotated, Literal

from pydantic import BaseModel, Field, model_validator

Hora = Annotated[str, Field(pattern=r"^([01]\d|2[0-3]):[0-5]\d$", examples=["08:00"])]


class Jornada(BaseModel):
    inicio: Hora = "08:00"
    fin: Hora = "18:00"
    colacion: list[Hora] = ["13:00", "14:00"]


class Obra(BaseModel):
    id: str
    nombre: str
    fecha: str
    jornada: Jornada = Jornada()


class Zona(BaseModel):
    id: str
    nombre: str
    exterior: bool
    capacidad_personas: int = Field(ge=1)


class Cuadrilla(BaseModel):
    id: str
    nombre: str
    personas: int = Field(ge=1)
    especialidad: str
    hora_llegada: Hora


class Maquina(BaseModel):
    id: str
    tipo: str
    zona_base: str
    desde: Hora
    hasta: Hora
    carga_suspendida: bool


class Tarea(BaseModel):
    id: str
    nombre: str
    zona: str
    cuadrilla: str
    maquina: str | None = None
    inicio_plan: Hora
    dur_min_h: float = Field(gt=0)
    dur_probable_h: float = Field(gt=0)
    dur_max_h: float = Field(gt=0)
    altura: bool
    sol: bool
    material: str = ""
    peso_kg: float = 0
    depende_de: list[str] = []
    fija: bool = False

    @model_validator(mode="after")
    def duraciones_ordenadas(self):
        if not self.dur_min_h <= self.dur_probable_h <= self.dur_max_h:
            raise ValueError(f"{self.id}: debe cumplirse dur_min_h <= dur_probable_h <= dur_max_h")
        return self


Rol = Literal["constructor", "soldador", "operador_maquinaria", "ingeniero", "prevencionista", "supervisor"]


class Trabajador(BaseModel):
    id: str
    alias: str
    rol: Rol
    cuadrilla: str | None = None
    consentimiento: bool
    fecha_consentimiento: str | None = None


class Plan(BaseModel):
    obra: Obra
    zonas: list[Zona] = Field(min_length=1)
    cuadrillas: list[Cuadrilla] = Field(min_length=1)
    maquinas: list[Maquina] = []
    tareas: list[Tarea] = Field(min_length=1)
    trabajadores: list[Trabajador] = []

    @model_validator(mode="after")
    def referencias_validas(self):
        zonas = {z.id for z in self.zonas}
        cuadrillas = {c.id for c in self.cuadrillas}
        maquinas = {m.id for m in self.maquinas}
        tareas = {t.id for t in self.tareas}
        errores = []
        for t in self.tareas:
            if t.zona not in zonas:
                errores.append(f"{t.id}: zona {t.zona} no existe")
            if t.cuadrilla not in cuadrillas:
                errores.append(f"{t.id}: cuadrilla {t.cuadrilla} no existe")
            if t.maquina and t.maquina not in maquinas:
                errores.append(f"{t.id}: maquina {t.maquina} no existe")
            for d in t.depende_de:
                if d not in tareas:
                    errores.append(f"{t.id}: depende de {d}, que no existe")
        for w in self.trabajadores:
            if w.cuadrilla and w.cuadrilla not in cuadrillas:
                errores.append(f"{w.id}: cuadrilla {w.cuadrilla} no existe")
        for m in self.maquinas:
            if m.zona_base not in zonas:
                errores.append(f"{m.id}: zona_base {m.zona_base} no existe")
        if errores:
            raise ValueError("; ".join(errores))
        return self


CodigoPeligro = Literal["silla", "escalera", "material_desordenado",
                        "PELIGRO:CARGA", "PELIGRO:CAIDA", "PELIGRO:DESORDEN"]


class Observado(BaseModel):
    zona: str
    hora: int = Field(ge=8, le=17)
    ts: str | None = None
    personas: int = Field(ge=0)
    no_identificadas: int = Field(0, ge=0)
    sin_casco: int = Field(0, ge=0)
    sin_chaleco: int = Field(0, ge=0)
    cerca_de_peligro: int = Field(0, ge=0)
    peligros: list[CodigoPeligro] = []
    temperatura_c: float | None = None
    humedad: float | None = None


class Clima(BaseModel):
    hora: int = Field(ge=8, le=17)
    temperatura_c: float
    humedad: float = Field(ge=0, le=100)


class SimularPeticion(BaseModel):
    plan: Plan
    observado: list[Observado] = []
    clima: list[Clima] = []  # pronóstico por hora; si falta, el motor usa un perfil típico
    n_sim: int = Field(5000, ge=100, le=100_000)
    semilla: int | None = None


class OptimizarPeticion(BaseModel):
    plan: Plan
    observado: list[Observado] = []
    clima: list[Clima] = []
    atraso_max_h: float = Field(1.0, ge=0)
    n_sim: int = Field(2000, ge=100, le=100_000)
    semilla: int | None = None
