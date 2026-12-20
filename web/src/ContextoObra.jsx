import React from 'react';
import { ArrowDown, ArrowRight, Bot, BrainCircuit, Camera, Monitor, Server, UserCheck } from 'lucide-react';
import { cuenta } from './pendientes.js';
import './contexto-obra.css';

const fecha = f => /^\d{4}-\d{2}-\d{2}$/.test(f || '') ? f.split('-').reverse().join('-') : null;

// Qué es la obra, con los datos del plan cargado: nombre, jornada, zonas, cuadrillas y lo que se hace hoy.
export function ContextoObra({ plan, tareasMax = 4, oscuro = false }) {
  const obra = plan?.obra || {};
  const zonas = plan?.zonas || [], cuadrillas = plan?.cuadrillas || [], maquinas = plan?.maquinas || [];
  const tareas = [...(plan?.tareas || [])].sort((a, b) => String(a.inicio_plan).localeCompare(String(b.inicio_plan)));
  const personas = cuadrillas.reduce((n, c) => n + (Number(c.personas) || 0), 0);
  const nombreZona = id => zonas.find(z => z.id === id)?.nombre || id;
  const jornada = obra.jornada?.inicio && obra.jornada?.fin ? obra.jornada.inicio + ' a ' + obra.jornada.fin : null;
  return <div className={'contextoobra' + (oscuro ? ' oscuro' : '')}>
    <span className="contextoeyebrow">La obra</span>
    <h3>{obra.nombre || 'Obra sin plan cargado'}</h3>
    <p className="contextolinea">{[fecha(obra.fecha) && 'Jornada del ' + fecha(obra.fecha), jornada].filter(Boolean).join(' · ') || 'Cuando se cargue el plan del día verás aquí su jornada.'}</p>
    <dl className="contextocifras">
      <div><dt>Zonas</dt><dd>{zonas.length}</dd></div>
      <div><dt>Cuadrillas</dt><dd>{cuadrillas.length}</dd></div>
      <div><dt>Personas</dt><dd>{personas}</dd></div>
      <div><dt>Máquinas</dt><dd>{maquinas.length}</dd></div>
    </dl>
    {tareas.length > 0 && <><span className="contextoeyebrow">Hoy se trabaja en</span>
      <ul className="contextotareas">{tareas.slice(0, tareasMax).map(t => <li key={t.id}><time>{t.inicio_plan}</time><span>{t.nombre}<small>{nombreZona(t.zona)}</small></span></li>)}</ul>
      {tareas.length > tareasMax && <p className="contextomas">y {cuenta(tareas.length - tareasMax, 'tarea más', 'tareas más')} en el plan del día.</p>}</>}
  </div>;
}

const piezas = [
  { id: 'terreno', icon: Camera, titulo: 'Cámaras y visión', tec: 'Python · YOLO-World · OpenVINO', texto: 'Cámara de casco y cámara superior. Detectan personas, EPP, peligros y QR, y censuran a quien no dio consentimiento.' },
  { id: 'backend', icon: Server, titulo: 'Backend y agentes', tec: 'Spring Boot · Postgres · WebSocket', texto: 'Recibe los eventos, crea alertas y guarda consentimientos. Ahí conversan Halcón (área) y Baqueano (terreno).' },
  { id: 'motor', icon: BrainCircuit, titulo: 'Motor de riesgo', tec: 'FastAPI · NumPy · Monte Carlo', texto: 'Simula miles de jornadas: riesgo de caída y golpe por zona y hora, y escenarios que lo bajan.' },
  { id: 'ia', icon: Bot, titulo: 'Plan con IA', tec: 'Claude · DS 594 · Ley 16.744', texto: 'Escribe la recomendación con los números del motor y cita la normativa. No inventa cifras.' },
  { id: 'web', icon: Monitor, titulo: 'Esta plataforma', tec: 'React · three.js · Railway', texto: 'Plano, escena 3D, cámara censurada, alertas y plan. Todo en vivo por WebSocket.' },
  { id: 'persona', icon: UserCheck, titulo: 'Tú decides', tec: 'Jefe de obra · prevencionista', texto: 'Ningún cambio llega a terreno sin que una persona lo apruebe.' }
];
const flechas = ['eventos censurados', 'plan y observaciones', 'riesgo por zona', 'recomendación', 'aprobación'];

// Arquitectura actual del proyecto, de la cámara a la decisión.
export function Arquitectura({ oscuro = false }) {
  return <div className={'arquitectura' + (oscuro ? ' oscuro' : '')}>
    <ol className="arqflujo">{piezas.map((p, i) => { const Icon = p.icon; return <React.Fragment key={p.id}>
      <li className={'arqpieza arq-' + p.id}><span className="arqicono"><Icon size={20} aria-hidden="true"/></span>
        <strong>{p.titulo}</strong><small>{p.tec}</small><p>{p.texto}</p></li>
      {i < piezas.length - 1 && <li className="arqflecha" aria-hidden="true"><ArrowRight className="horizontal" size={16}/><ArrowDown className="vertical" size={16}/><span>{flechas[i]}</span></li>}
    </React.Fragment>; })}</ol>
    <p className="arqvuelta">↺ La instrucción aprobada vuelve a terreno: al celular del portador y a la cámara, que avisa si alguien entra sin el rol permitido.</p>
  </div>;
}
