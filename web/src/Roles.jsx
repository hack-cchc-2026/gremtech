import React from 'react';
import './trabajadores.css';
import { ClipboardCheck, DraftingCompass, Flame, Forklift, HardHat, ShieldCheck, UserRound } from 'lucide-react';

export const roles = ['constructor', 'soldador', 'operador_maquinaria', 'ingeniero', 'prevencionista', 'supervisor'];
export const roleLabels = { constructor: 'Constructor', soldador: 'Soldador', operador_maquinaria: 'Operador de maquinaria',
  ingeniero: 'Ingeniero', prevencionista: 'Prevencionista', supervisor: 'Supervisor' };
const iconos = { constructor: HardHat, soldador: Flame, operador_maquinaria: Forklift, ingeniero: DraftingCompass,
  prevencionista: ShieldCheck, supervisor: ClipboardCheck };
const tareas = { constructor: 'Obra gruesa y moldajes', soldador: 'Uniones y enfierradura', operador_maquinaria: 'Grúa, horquilla y excavadora',
  ingeniero: 'Planos y control técnico', prevencionista: 'Seguridad y normativa', supervisor: 'Coordina la cuadrilla' };

// Símbolo pequeño junto al rol de alguien ya registrado.
export function SimboloRol({ rol, size = 16 }) {
  const Icono = iconos[rol] || UserRound;
  return <span className={'simbolorol rol-' + (rol || 'otro')} title={roleLabels[rol] || rol}><Icono size={size} aria-hidden="true"/></span>;
}

// Pictograma tipo señalética de obra (círculo de obligación) para elegir el rol al registrar.
export function PictogramaRol({ rol }) {
  const Icono = iconos[rol] || UserRound;
  return <span className="pictogramarol"><span className="pictogramarol-disco"><Icono size={30} strokeWidth={1.9} aria-hidden="true"/></span>
    <strong>{roleLabels[rol] || rol}</strong><small>{tareas[rol]}</small></span>;
}
