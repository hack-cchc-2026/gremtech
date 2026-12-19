import React, { useState } from 'react';
import { ArrowRight, ClipboardList, MessagesSquare } from 'lucide-react';
import example from '../../docs/ejemplos/ws_agente.json';
import { agentActions, agentNames } from './agentData.js';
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
      <span className="agentaction">{agentActions[message.accion] || message.accion || 'Acción sin informar'}</span>
      <time dateTime={message.ts || undefined}>{formatTime(message.ts)}</time>
    </div>
    <strong className="agentdirection">{agentNames[message.de] || message.de || 'Origen sin informar'}
      <ArrowRight size={16} aria-label="hacia"/> {agentNames[message.para] || message.para || 'Destino sin informar'}</strong>
    <p>{message.texto}</p>
    <div className="agentrefs">
      {message.zona && <span>Zona {message.zona}</span>}
      {refs.map(([label, value]) => <span key={label}>{label} · {value}</span>)}
      {message.modelo && <span>Modelo · {message.modelo}</span>}
    </div>
  </li>;
}

export default function PanelAgentes({ messages = [], connected, onArea }) {
  const [source, setSource] = useState('live');
  const [zone, setZone] = useState('all');
  const sourceMessages = source === 'example' ? [example] : messages.filter(m => m.es_ejemplo !== true);
  const zones = [...new Set(sourceMessages.map(m => m.zona).filter(Boolean))].sort();
  const visible = zone === 'all' ? sourceMessages : sourceMessages.filter(m => m.zona === zone);
  return <section className="agentpanel" aria-labelledby="agent-title">
    <header className="agentheading">
      <div><p className="areaeyebrow">Coordinación de obra</p><h1 id="agent-title">Panel de agentes</h1>
        <p>Consulta cómo el agente de área solicita revisiones y cómo el agente de terreno comunica sus hallazgos.</p></div>
      <button className="agentlink" type="button" onClick={onArea}>Ver obra desde arriba <ArrowRight size={16} aria-hidden="true"/></button>
    </header>
    <div className="agentroles">
      <article><h2>Agente de área</h2><p>Observa la obra desde arriba y puede pedir una inspección cuando falta detalle.</p></article>
      <article><h2>Agente de terreno</h2><p>Revisa la zona en terreno y comunica la recepción o los hallazgos disponibles.</p></article>
    </div>
    <article className="agentlog">
      <div className="agentloghead"><div><h2><MessagesSquare size={20} aria-hidden="true"/> Conversación</h2>
        <p role="status">{source === 'example' ? 'Ejemplo del contrato · no es actividad en vivo' : connected ? 'WebSocket conectado · mensajes recibidos en esta sesión' : 'WebSocket desconectado · se muestran los mensajes recibidos'}</p></div>
        <label>Fuente<select value={source} onChange={e => { setSource(e.target.value); setZone('all'); }}>
          <option value="live">Mensajes en vivo</option><option value="example">Ejemplo del contrato</option>
        </select></label>
        <label>Zona<select value={zone} onChange={e => setZone(e.target.value)}>
          <option value="all">Todas</option>{zones.map(z => <option key={z} value={z}>{z}</option>)}
        </select></label>
      </div>
      {visible.length ? <ol className="agenttimeline">{visible.map(m => <Message key={m.id} message={m}/>)}</ol> :
        <div className="agentempty"><ClipboardList size={24} aria-hidden="true"/><strong>Sin mensajes para mostrar</strong>
          <p>{zone !== 'all' ? 'Prueba con otra zona.' : 'Los mensajes de agentes aparecerán aquí cuando el backend los publique.'}</p>
          {source === 'live' && <button className="agentlink" type="button" onClick={() => { setSource('example'); setZone('all'); }}>Ver ejemplo del contrato</button>}
        </div>}
    </article>
  </section>;
}
