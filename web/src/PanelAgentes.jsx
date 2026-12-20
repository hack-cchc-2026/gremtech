import React, { useState } from 'react';
import { ArrowRight, Eye, HardHat, MessagesSquare } from 'lucide-react';
import example from '../../docs/ejemplos/ws_agente.json';
import { agentActions, agentNames } from './agentData.js';
import { Estado } from './Guia';
import Slides from './Slides';
import './panel-agentes.css';

function formatTime(ts) {
  const date = new Date(ts);
  return ts && !Number.isNaN(date.getTime())
    ? date.toLocaleString('es-CL', { dateStyle: 'short', timeStyle: 'medium' })
    : 'Hora sin informar';
}

function Message({ message }) {
  const refs = [
    ['Instrucción', message.refs?.instruccion_id],
    ['Alerta', message.refs?.alerta_id],
    ['Recomendación', message.refs?.recomendacion_id]
  ].filter(([, value]) => value);
  return <li className="agentmessage">
    <div className="agentmeta">
      <span className="agentaction">{agentActions[message.accion] || message.accion || 'Acción sin informar'}{message.zona && ' · Zona ' + message.zona}</span>
      {message.es_ejemplo === true && <span className="agentejemplo">Marcado como ejemplo por el sistema</span>}
      <time dateTime={message.ts || undefined}>{formatTime(message.ts)}</time>
    </div>
    <strong className="agentdirection">{agentNames[message.de] || message.de || 'Origen sin informar'}
      <ArrowRight size={16} aria-label="hacia"/> {agentNames[message.para] || message.para || 'Destino sin informar'}</strong>
    <p>{message.texto}</p>
    {(refs.length > 0 || message.modelo) && <details className="masdetalle"><summary>Referencias</summary><div className="agentrefs">
      {refs.map(([label, value]) => <span key={label}>{label} · {value}</span>)}
      {message.modelo && <span>Modelo · {message.modelo}</span>}
    </div></details>}
  </li>;
}

const PRIMEROS = 4;

export default function PanelAgentes({ messages = [], historial, connected, go, destino }) {
  const [cuantos, setCuantos] = useState(PRIMEROS);
  const [source, setSource] = useState('live');
  const [zone, setZone] = useState('all');
  const sourceMessages = source === 'example' ? [example] : messages;
  const zones = [...new Set(sourceMessages.map(m => m.zona).filter(Boolean))].sort();
  const visible = zone === 'all' ? sourceMessages : sourceMessages.filter(m => m.zona === zone);
  return <div className="agentpanel"><Slides id="agents" go={go} destino={destino} slides={[
    { id: 'conversacion', titulo: 'Conversación', ayuda: source === 'example' ? 'Estás viendo un mensaje de ejemplo, no actividad en vivo.' : connected ? (historial ? 'Del más nuevo al más antiguo. Incluye los mensajes guardados antes de que entraras.' : 'Se muestran los mensajes recibidos desde que entraste.') : 'Sin conexión. Se muestran los mensajes recibidos antes del corte.',
      extra: <div className="agentfiltros"><label className="campohora">Mostrar<select value={source} onChange={e => { setSource(e.target.value); setZone('all'); setCuantos(PRIMEROS); }}>
          <option value="live">De la obra</option><option value="example">Ejemplo</option></select></label>
        {zones.length > 1 && <label className="campohora">Zona<select value={zone} onChange={e => { setZone(e.target.value); setCuantos(PRIMEROS); }}>
          <option value="all">Todas</option>{zones.map(z => <option key={z} value={z}>{z}</option>)}</select></label>}</div>,
      contenido: <>{source === 'example' && <p className="datasourcelabel" role="status">Mensaje de ejemplo, no es actividad en vivo</p>}
        {visible.length ? <><ol className="agenttimeline">{visible.slice(0, cuantos).map(m => <Message key={m.id} message={m}/>)}</ol>
          {visible.length > cuantos && <button className="agentlink" type="button" onClick={() => setCuantos(n => n + 10)}>Ver mensajes anteriores ({visible.length - cuantos})</button>}</> :
        <Estado icon={MessagesSquare} titulo="Todavía no hay mensajes" accion={source === 'live' && <button className="agentlink" type="button" onClick={() => { setSource('example'); setZone('all'); }}>Ver un mensaje de ejemplo</button>}>
          {zone !== 'all' ? 'No hay mensajes de esta zona. Prueba con otra.' : 'Cuando los agentes conversen, podrás leerlo aquí.'}</Estado>}</> },
    { id: 'quienes', titulo: 'Quiénes conversan', contenido: <div className="cierre">
      <div><span className="icono" aria-hidden="true"><Eye size={28}/></span><h3>Agente de área</h3><p>Mira la obra desde arriba y pide inspecciones.</p></div>
      <div><span className="icono" aria-hidden="true"><HardHat size={28}/></span><h3>Agente de terreno</h3><p>Revisa la zona de cerca y cuenta lo que encontró.</p></div></div> }
  ]}/></div>;
}
