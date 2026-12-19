import React, { useState } from 'react';
import { AlertTriangle, ArrowUpRight, ClipboardList, Download, FileText, Map, ShieldCheck, Users } from 'lucide-react';
import { RiskComparison, SceneButton } from './SceneViewer';
import RiskGuide from './RiskGuide';
import { InfoHelp, UiDialog } from './UiHelp';
import { useDailyScenes } from './scenes';
import { AlertReview, alertLevel } from './AlertReview';
import { VerSimulacion } from './SimulacionEscena';
import { ESTADOS, descargarCsv, escenasCsv, nombrePeligros, rankingPorZona, useEscenas } from './escenas';

export function consentState(worker) {
  if (worker.consentimiento) return 'Vigente';
  // El backend conserva la fecha del consentimiento al revocarlo.
  return worker.fecha_consentimiento ? 'Revocado' : 'Pendiente';
}

export function StateBadge({ state }) {
  return <span className={'statebadge state-' + state.toLowerCase().replaceAll(' ', '-')}><i aria-hidden="true"/>{state}</span>;
}

const hours = Array.from({ length: 10 }, (_, i) => i + 8);
const riskLabel = n => n >= 3 ? 'Alto' : n >= 1.5 ? 'Medio' : 'Bajo';
const riskClass = n => n >= 3 ? 'high' : n >= 1.5 ? 'medium' : 'low';
const number = n => Number(n).toLocaleString('es-CL', { maximumFractionDigits: 2 });

function PeligrosDelDia({ escenas, error, fecha, connected, onVer }) {
  const ranking = rankingPorZona(escenas);
  const hora = e => String(e.hora).padStart(2, '0') + ':00';
  return <article className="panelcard peligrosdia">
    <div className="panelcardhead"><h2><AlertTriangle size={19}/> Peligros del día</h2>
      <button type="button" disabled={!escenas.length} onClick={() => descargarCsv('peligros-' + (fecha || 'del-dia') + '.csv', escenasCsv(escenas))}>
        <Download size={15} aria-hidden="true"/> Descargar resumen (CSV)</button></div>
    {error && <p className="panelerror" role="alert">No se pudieron cargar las escenas. {error}</p>}
    {!escenas.length && !error && <p className="panelhint">{connected ? 'No hay escenas registradas. Se guardan 24 h.' : 'Esperando conexión con el backend.'}</p>}
    {escenas.length > 0 && <>
      <p className="panelhint">Escenas por zona, de más a menos recurrentes (conteo de lo registrado; las escenas se guardan 24 h).</p>
      <ul className="rankingzonas">{ranking.map(z => <li key={z.zona}><strong>{z.total}</strong>{z.zona} · {z.abiertas} abiertas
        {z.silla ? ' · ' + z.silla + ' silla' : ''}{z.escalera ? ' · ' + z.escalera + ' escalera' : ''}</li>)}</ul>
      <table><thead><tr><th>Hora</th><th>Zona</th><th>Peligro</th><th>Estado</th><th><span className="sr-only">Abrir</span></th></tr></thead>
        <tbody>{escenas.map(e => <tr key={e.id}>
          <td>{hora(e)}</td><td>{e.zona}</td><td>{nombrePeligros(e)}{e.es_ejemplo && <span className="escenaetiqueta ejemplo">ejemplo</span>}</td>
          <td>{ESTADOS[e.estado] || e.estado}</td>
          <td><button type="button" onClick={() => onVer(e.id)} aria-label={'Ver simulación de ' + e.id}>Ver simulación</button></td>
        </tr>)}</tbody></table>
    </>}
  </article>;
}

function DailyReport({ obra, fecha, zones, cells, alerts, reviews, scenes, escenas = [] }) {
  const dailyAlerts = fecha ? alerts.filter(a => a.ts?.slice(0, 10) === fecha) : [];
  return <section className="dailyprint" aria-label="Resumen diario imprimible">
    <h1>Reporte diario de riesgo</h1><p>{obra} · {fecha || 'Fecha del plan no disponible'}</p>
    <table><thead><tr><th>Zona</th>{hours.map(h => <th key={h}>{h}:00</th>)}</tr></thead>
      <tbody>{zones.map(z => <tr key={z.id}><th>{z.id} · {z.nombre}</th>{hours.map(h => {
        const cell = cells.find(c => c.zona === z.id && c.hora === h);
        return <td key={h}>{cell ? `${number(cell.indice)} (${riskLabel(cell.indice)})` : '—'}</td>;
      })}</tr>)}</tbody></table>
    <h2>Alertas recibidas en la fecha del plan</h2>
    {!fecha ? <p>Sin fecha para filtrar alertas.</p> : !dailyAlerts.length ? <p>Sin alertas recibidas para esta fecha.</p> :
      <ul>{dailyAlerts.map(a => <li key={a.id}>{a.zona} · {reviews ? alertLevel(a, reviews) : a.severidad} · {a.mensaje}</li>)}</ul>}
    <h2>Recurrencia por zona</h2>
    <DailyZones zones={zones} alerts={dailyAlerts} fecha={fecha} scenes={scenes}/>
    {scenes.state === 'ready' && <><h2>Escenas del día</h2>
      {scenes.items.length ? <ul>{scenes.items.map(s => <li key={s.id}>{s.zona} · {s.estado || 'Sin estado'} ·
        {(s.peligros || []).map(p => p.codigo).join(', ') || 'Peligro sin detalle'}</li>)}</ul> : <p>Sin escenas registradas.</p>}</>}
    <h2>Peligros del día (escenas)</h2>
    {!escenas.length ? <p>Sin escenas registradas.</p> : <ul>{rankingPorZona(escenas).map(z =>
      <li key={z.zona}>{z.zona} · {z.total} escenas ({z.abiertas} abiertas)</li>)}</ul>}
    <p>Resumen de los datos disponibles en la aplicación.</p>
  </section>;
}

function DailyZones({ zones, alerts, fecha, scenes }) {
  return <div className="dailyzones">{zones.map(z => <div key={z.id}>
    <strong>{z.id}</strong><small>{z.nombre}</small>
    <span>{fecha ? alerts.filter(a => a.zona === z.id).length + ' alertas' : 'Sin fecha'}</span>
    <small>{scenes.state === 'ready' ? scenes.items.filter(s => s.zona === z.id).length + ' escenas' :
      scenes.state === 'loading' ? 'Cargando escenas' : 'Escenas no disponibles'}</small>
  </div>)}</div>;
}

export default function PanelPrevencionista({ cells, alerts, go, openRisk, recommendation, obra, zoneList = [], connected = false,
  workers = [], changes = [], backendStatus = '', backendError = '', fecha, reviews, riskExample, planFallback, planPending }) {
  const [hour, setHour] = useState(11);
  const [verEscena, setVerEscena] = useState(null);
  const peligros = useEscenas(connected, fecha, alerts);
  const [reportOpen, setReportOpen] = useState(false);
  const scenes = useDailyScenes(fecha);
  const dailyAlerts = fecha ? alerts.filter(a => a.ts?.slice(0, 10) === fecha) : [];
  const zones = zoneList.map(z => ({ ...z, cell: cells.find(c => c.zona === z.id && c.hora === hour) }));
  const measured = zones.filter(z => z.cell);
  const critical = measured.filter(z => z.cell.indice >= 3).length;
  const pending = workers.filter(w => consentState(w) === 'Pendiente').length;
  const revoked = workers.filter(w => consentState(w) === 'Revocado').length;
  const urgent = alerts.filter(a => reviews ? alertLevel(a, reviews) === 'alto' : a.severidad?.toLowerCase() === 'alta' && !a.falso_positivo);
  const loading = ['Conectando', 'Reconectando'].includes(backendStatus);
  const factorZone = [...measured].sort((a, b) => b.cell.indice - a.cell.indice)[0];
  const reviewFactors = () => factorZone ? openRisk(factorZone.id, hour) : go('risk');
  const tasks = [
    { label: 'Validar trabajadores', detail: loading ? 'Cargando registros' : `${workers.length} registros`, state: 'Revisión manual', action: () => go('workers') },
    { label: 'Revisar consentimientos', detail: `${pending} pendientes · ${revoked} revocados`, state: revoked ? 'Revocado' : pending ? 'Pendiente' : workers.length ? 'Vigente' : 'Sin datos', action: () => go('workers') },
    { label: 'Consultar factores del día', detail: factorZone ? `Mayor índice en ${factorZone.id}` : 'Sin mediciones', state: factorZone ? 'Disponible' : loading ? 'Cargando' : 'Sin datos', action: reviewFactors },
    { label: 'Atender alertas críticas', detail: connected ? `${urgent.length} alertas de riesgo alto` : 'Conexión pendiente', state: urgent.length ? 'Crítico' : loading ? 'Cargando' : connected ? 'Sin alertas' : 'Sin datos', action: () => go('live') },
    { label: 'Revisar zonas', detail: 'Revisión sin registro', state: 'Revisión manual', action: () => go('risk') }
  ];
  return <section className="prevention-panel">
    <div className="panelheading">
      <div className="paneltitle"><h1>Panel del prevencionista</h1><p>{obra} · Revisa las zonas y decide qué atender primero.</p></div>
      <div className="panelheadactions"><StateBadge state={connected ? 'Conectado' : loading ? 'Cargando' : 'Sin conexión'}/>
        <button className="reportbutton" aria-haspopup="dialog" onClick={() => setReportOpen(true)}><FileText size={17}/> Reporte diario</button></div>
    </div>
    <p className="uisource">{planPending ? 'Esperando plan de la empresa.' : planFallback ? 'Plan de ejemplo local · esperando el plan del backend.' : 'Plan recibido del backend.'} {' '}
      {riskExample === true ? 'Riesgo calculado con datos de ejemplo.' : riskExample === false ? 'Riesgo recibido del motor Monte Carlo.' : 'El modo del motor aún no está informado.'}</p>
    {backendError && <p className="panelerror" role="alert">No se pudieron cargar todos los datos. {backendError}</p>}
    <section className="taskboard" aria-labelledby="task-title" aria-busy={loading}>
      <div className="taskhead"><h2 id="task-title">Pendientes y revisiones</h2><span>Accesos de la jornada</span></div>
      <div className="tasklist">{tasks.map(t => <button className="taskitem" key={t.label} onClick={t.action}>
        <span className="tasklabel">{t.label}<ArrowUpRight size={16} aria-hidden="true"/></span>
        <span className="taskdetail">{t.detail}</span><StateBadge state={loading && t.state !== 'Crítico' ? 'Cargando' : t.state}/>
      </button>)}</div>
    </section>
    <UiDialog open={reportOpen} onClose={() => setReportOpen(false)} title="Reporte diario" className="reportdialog">
      <div className="reportactions"><button type="button" onClick={() => window.print()}>Imprimir reporte</button>
        <button type="button" disabled={!peligros.escenas.length} onClick={() => descargarCsv('peligros-' + (fecha || 'del-dia') + '.csv', escenasCsv(peligros.escenas))}>Descargar peligros (CSV)</button></div>
      <section className="dailyoverview" aria-label="Resumen del reporte">
      <p>Resumen del plan y de las alertas recibidas para la fecha indicada.</p>
      <p>{fecha || 'Fecha no disponible'} · Recurrencia de alertas recibidas</p>
      <DailyZones zones={zones} alerts={dailyAlerts} fecha={fecha} scenes={scenes}/>
      <p>{scenes.state === 'ready' ? scenes.items.length + ' escenas disponibles para la fecha.' :
        scenes.state === 'loading' ? 'Cargando escenas…' : 'El detalle de escenas requiere el servicio v1.3.'}</p>
      {scenes.state === 'ready' && scenes.items.map(s => <div className="dailyrecurrence" key={s.id}>
        <span>{s.zona} · {s.estado || 'Sin estado'} · {(s.peligros || []).map(p => p.codigo).join(', ')}</span>
        {s.id && <SceneButton alert={{ escena_id: s.id, zona: s.zona }} changes={changes}/>}
      </div>)}
    </section></UiDialog>
    <div className="summaryrow">
      <div><span>Zonas con riesgo alto</span><strong>{measured.length ? <>{critical} <small>de {measured.length}</small></> : '—'}</strong></div>
      <div><span>Alertas recibidas</span><strong>{connected || alerts.length ? alerts.length : '—'}</strong></div>
      <div><span>Recomendación</span><strong className="summarytext">{recommendation ? (recommendation.estado === 'borrador' ? 'Por revisar' : recommendation.estado) : 'Sin generar'}</strong></div>
    </div>
    {changes.length > 0 && <RiskComparison before={changes[changes.length - 1].before}
      after={changes[changes.length - 1].after} label="Último cambio recibido del motor"/>}
    <div className="panelgrid">
      <article className="panelcard riskboard">
        <div className="panelcardhead"><h2><Map size={19}/> Riesgo por zona</h2><button onClick={() => go('risk')}>Abrir mapa <ArrowUpRight size={15}/></button></div>
        <p className="panelhint">Compara zonas a una hora determinada. Selecciona una zona para revisar sus factores.</p>
        <div className="boardtoolbar"><span>Índice por hora <InfoHelp label="Índice de riesgo">Un índice de 1 corresponde a la referencia del motor. Los colores indican rangos orientativos de la interfaz.</InfoHelp></span><label className="panelhour">Hora
          <select value={hour} onChange={e=>setHour(Number(e.target.value))}>
            {hours.map(h=><option key={h} value={h}>{h}:00</option>)}
          </select></label></div>
        <RiskGuide zones={zones} hour={hour}/>
        <div className="panelzones">{zones.map(z => <button key={z.id} disabled={!z.cell}
          className={'panelzone ' + (z.cell ? riskClass(z.cell.indice) : 'unknown')}
          onClick={() => openRisk(z.id, hour)}>
          <span className="zonecap"><b>{z.id}</b><ArrowUpRight size={15} aria-hidden="true"/></span>
          <span className="zoneidentity">{z.nombre}</span>
          <span className="zonemetric"><strong>{z.cell ? number(z.cell.indice) : '—'}</strong>
            <StateBadge state={z.cell ? 'Riesgo ' + riskLabel(z.cell.indice).toLowerCase() : loading ? 'Cargando' : 'Sin medición'}/></span>
        </button>)}</div>
        {!zones.length && <p className="panelhint">{loading ? 'Cargando zonas…' : 'No hay zonas disponibles. Revisa el plan activo.'}</p>}
      </article>
      <article className="panelcard alertboard">
        <div className="panelcardhead"><h2><AlertTriangle size={19}/> Alertas recientes</h2><button onClick={() => go('live')}>Ver en vivo <ArrowUpRight size={15}/></button></div>
        <p className="panelhint">El backend comunica los avisos. Evalúa cada uno según lo observado en terreno.</p>
        {alerts.length === 0 && <p className="panelhint">{loading ? 'Cargando alertas…' : connected ? 'No hay alertas registradas.' : 'Esperando conexión con el backend.'}</p>}
        {alerts.slice(0, 3).map(a => <AlertReview key={a.id} alert={a} reviews={reviews} escenas={peligros.escenas}/>) }
      </article>
      <PeligrosDelDia escenas={peligros.escenas} error={peligros.error} fecha={fecha} connected={connected} onVer={setVerEscena}/>
      <article className="panelcard actionboard">
        <div className="panelcardhead"><h2><ShieldCheck size={19}/> Recomendación</h2></div>
        <p>{recommendation?.resumen || 'No hay recomendaciones disponibles.'}</p>
        <button className="panelaction" onClick={() => go('scenarios')}><ClipboardList size={16}/> Revisar escenarios</button>
      </article>
      <article className="panelcard actionboard">
        <div className="panelcardhead"><h2><Users size={19}/> Trabajadores</h2></div>
        <p className="panelhint">Gestiona los registros y el consentimiento.</p>
        <button className="panelaction" onClick={() => go('workers')}>Abrir registros <ArrowUpRight size={15}/></button>
      </article>
    </div>
    <DailyReport obra={obra} fecha={fecha} zones={zones} cells={cells} alerts={alerts} reviews={reviews} scenes={scenes} escenas={peligros.escenas}/>
    {verEscena && <VerSimulacion escenaId={verEscena} onClose={() => { setVerEscena(null); peligros.reload(); }}
      onEstado={(estado) => {
        peligros.reload();
        const alerta = alerts.find(a => a.escena_id === verEscena);
        if (estado === 'falso_positivo' && alerta && reviews) reviews.save(alerta.id, 'descartada');
      }}/>}
  </section>;
}
