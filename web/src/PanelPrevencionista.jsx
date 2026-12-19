import React from 'react';
import { AlertTriangle, ArrowUpRight, ClipboardList, Map, ShieldCheck, Users } from 'lucide-react';

export default function PanelPrevencionista({ cells, alerts, go, openRisk, recommendation, company }) {
  const hour = 11;
  const zones = ['Z-A', 'Z-B', 'Z-C', 'Z-D'].map(zona => cells.find(c => c.zona === zona && c.hora === hour)).filter(Boolean);
  const critical = zones.filter(c => c.indice >= 3).length;
  const riskLabel = n => n >= 3 ? 'Alto' : n >= 1.5 ? 'Medio' : 'Bajo';
  const riskClass = n => n >= 3 ? 'high' : n >= 1.5 ? 'medium' : 'low';
  const number = n => n.toLocaleString('es-CL', { maximumFractionDigits: 2 });
  return <section className="prevention-panel">
    <div className="panelheading">
      <div><div className="eyebrow">GESTIÓN DE OBRA</div><h1>Panel del prevencionista</h1>
        <p>{company.name} · {company.work}</p></div>
      <span className="paneltag"><i/> Datos de ejemplo · {hour}:00</span>
    </div>
    <div className="summaryrow">
      <div><span>Zonas con riesgo alto</span><strong>{zones.length ? <>{critical} <small>de {zones.length}</small></> : '—'}</strong></div>
      <div><span>Alertas registradas</span><strong>{alerts.length}</strong></div>
      <div><span>Recomendación</span><strong className="summarytext">{recommendation ? 'Por revisar' : 'Sin datos'}</strong></div>
    </div>
    <div className="panelgrid">
      <article className="panelcard">
        <div className="panelcardhead"><h2><Map size={19}/> Riesgo por zona</h2><button onClick={() => go('risk')}>Ver mapa <ArrowUpRight size={15}/></button></div>
        <p className="panelhint">Índice relativo por zona a las {hour}:00.</p>
        {zones.length === 0 && <p className="panelhint">No hay mediciones de riesgo para esta empresa.</p>}
        <div className="panelzones">{zones.map(c => <button key={c.zona} className={'panelzone ' + riskClass(c.indice)} onClick={() => openRisk(c.zona, hour)}>
          <span>{c.zona}</span><strong>{number(c.indice)}</strong><small>{riskLabel(c.indice)}</small>
        </button>)}</div>
        <p className="panelhint">Selecciona una zona para revisar sus factores y horarios.</p>
      </article>
      <article className="panelcard">
        <div className="panelcardhead"><h2><AlertTriangle size={19}/> Alertas recientes</h2><button onClick={() => go('live')}>Ver en vivo <ArrowUpRight size={15}/></button></div>
        {alerts.length === 0 && <p className="panelhint">No hay alertas para esta empresa.</p>}
        {alerts.slice(0, 3).map(a => <div className="panelalert" key={a.id}><i/><div><strong>{a.mensaje}</strong><small>{a.zona} · Severidad {a.severidad}</small></div></div>)}
      </article>
      <article className="panelcard">
        <div className="panelcardhead"><h2><ShieldCheck size={19}/> Recomendación del agente</h2></div>
        <p>{recommendation?.resumen || 'No hay recomendaciones disponibles para esta empresa.'}</p>
        <button className="panelaction" onClick={() => go('scenarios')}><ClipboardList size={16}/> Revisar escenarios</button>
      </article>
      <article className="panelcard">
        <div className="panelcardhead"><h2><Users size={19}/> Trabajadores y consentimiento</h2></div>
        <p className="panelhint">Gestiona los registros y el estado de consentimiento de los trabajadores.</p>
        <button className="panelaction" onClick={() => go('workers')}>Abrir registros <ArrowUpRight size={15}/></button>
      </article>
    </div>
    <p className="panelfoot">Vista de demostración con datos locales. Los índices y las alertas se actualizarán al conectar los servicios.</p>
  </section>;
}
