import React, { useState } from 'react';
import { ArrowRight, Download, FileText, Printer, Scale } from 'lucide-react';
import { RiskComparison, SceneButton } from './SceneViewer';
import { ContextoObra } from './ContextoObra';
import RiskGuide from './RiskGuide';
import { UiDialog } from './UiHelp';
import { Estado, Nivel } from './Guia';
import Slides from './Slides';
import { errorAmable, estadoConexion, estadoRecomendacion } from './mensajes.js';
import { useDailyScenes } from './scenes';
import { alertasUrgentes, alertLevel, cuenta } from './pendientes.js';
import { VerSimulacion } from './SimulacionEscena';
import { ESTADOS, descargarCsv, escenasCsv, nombrePeligros, rankingPorZona, useEscenas } from './escenas';

export function StateBadge({ state }) {
  return <span className={'statebadge state-' + state.toLowerCase().replaceAll(' ', '-')}><i aria-hidden="true"/>{state}</span>;
}

const hours = Array.from({ length: 10 }, (_, i) => i + 8);
const riskLabel = n => n >= 3 ? 'Alto' : n >= 1.5 ? 'Medio' : 'Bajo';
const number = n => Number(n).toLocaleString('es-CL', { maximumFractionDigits: 2 });

function PeligrosDelDia({ escenas, error, connected, onVer }) {
  const hora = e => String(e.hora).padStart(2, '0') + ':00';
  return <div className="peligrosdia">
    {error && <Estado tono="error" titulo="No pudimos cargar los peligros del día">{errorAmable(error)}</Estado>}
    {!escenas.length && !error && <Estado titulo={connected ? 'No hay peligros registrados' : 'Aún no podemos mostrar los peligros'}>{connected ? 'Si la cámara detecta una silla o una escalera, aparecerá aquí.' : 'Aparecerán cuando se recupere la conexión con la obra.'}</Estado>}
    {escenas.length > 0 && <>
      <ul className="rankingzonas">{rankingPorZona(escenas).map(z => <li key={z.zona}><strong>{z.total}</strong>{z.zona} · {z.abiertas} sin resolver</li>)}</ul>
      <div className="tablascroll"><table><thead><tr><th>Hora</th><th>Zona</th><th>Peligro</th><th>Estado</th><th><span className="sr-only">Abrir</span></th></tr></thead>
        <tbody>{escenas.map(e => <tr key={e.id}>
          <td>{hora(e)}</td><td>{e.zona}</td><td>{nombrePeligros(e)}{e.es_ejemplo && <span className="escenaetiqueta ejemplo">ejemplo</span>}</td>
          <td>{ESTADOS[e.estado] || e.estado}</td>
          <td><button type="button" onClick={() => onVer(e.id)} aria-label={'Ver simulación de ' + e.id}>Ver simulación</button></td>
        </tr>)}</tbody></table></div>
    </>}
  </div>;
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
      <li key={z.zona}>{z.zona} · {cuenta(z.total, 'escena', 'escenas')} ({cuenta(z.abiertas, 'abierta', 'abiertas')})</li>)}</ul>}
    <p>Resumen de los datos disponibles en la aplicación.</p>
  </section>;
}

function DailyZones({ zones, alerts, fecha, scenes }) {
  return <div className="dailyzones">{zones.map(z => <div key={z.id}>
    <strong>{z.id}</strong><small>{z.nombre}</small>
    <span>{fecha ? cuenta(alerts.filter(a => a.zona === z.id).length, 'alerta', 'alertas') : 'Sin fecha'}</span>
    {scenes.state === 'ready' && <small>{scenes.items.filter(s => s.zona === z.id).length} peligros registrados</small>}
  </div>)}</div>;
}

export default function PanelPrevencionista({ cells, alerts, go, openRisk, recommendation, obra, plan, zoneList = [], connected = false,
  changes = [], backendStatus = '', fecha, reviews, planPending }) {
  const [hour, setHour] = useState(11);
  const [verEscena, setVerEscena] = useState(null);
  const peligros = useEscenas(connected, fecha, alerts);
  const [reportOpen, setReportOpen] = useState(false);
  const scenes = useDailyScenes(fecha);
  const dailyAlerts = fecha ? alerts.filter(a => a.ts?.slice(0, 10) === fecha) : [];
  const zones = zoneList.map(z => ({ ...z, cell: cells.find(c => c.zona === z.id && c.hora === hour) }));
  const measured = zones.filter(z => z.cell);
  const critical = measured.filter(z => z.cell.indice >= 3).length;
  const urgent = alertasUrgentes(alerts, reviews);
  const loading = estadoConexion(backendStatus).clave === 'cargando';
  const factorZone = [...measured].sort((a, b) => b.cell.indice - a.cell.indice)[0];
  const reviewFactors = () => factorZone ? openRisk(factorZone.id, hour) : go('risk');
  const ranking = [...zones].sort((a, b) => (b.cell?.indice ?? -1) - (a.cell?.indice ?? -1));
  const sinDatos = !measured.length && !alerts.length;
  const resumen = loading && sinDatos ? ['Estamos cargando la información de la obra', 'Espera un momento. Las zonas y los avisos aparecerán aquí.']
    : !connected && sinDatos ? ['Aún no recibimos información de la obra', 'Revisa que el sistema de la obra esté encendido. Esta pantalla se actualizará sola al recuperar la conexión.']
    : urgent.length ? [cuenta(urgent.length, 'alerta de riesgo alto necesita', 'alertas de riesgo alto necesitan') + ' tu atención',
      critical ? `Además, hay ${cuenta(critical, 'zona', 'zonas')} con riesgo alto a las ${hour}:00.` : measured.length ? `A las ${hour}:00 no hay zonas con riesgo alto estimado.` : 'Todavía no recibimos el riesgo estimado de las zonas.']
    : critical ? [cuenta(critical, 'zona tiene', 'zonas tienen') + ` riesgo alto a las ${hour}:00`, 'Revisa qué lo aumenta y comprueba las condiciones en terreno.']
    : !measured.length ? ['No hay alertas de riesgo alto', 'Todavía no recibimos el riesgo estimado de las zonas.']
    : [`Sin riesgos altos a las ${hour}:00`, 'Mantén los controles habituales: un riesgo bajo no significa que no haya peligro.'];
  const irAFactores = critical > 0 && !urgent.length;
  const tono = urgent.length || critical ? 'rojo' : connected && measured.length ? 'verde' : 'turquesa';
  return <section className="prevention-panel">
    <Slides id="home" go={go} slides={[
      { id: 'estado', titulo: 'Estado de la obra', libre: true, contenido: <>
        <div className={'estadoobra tono-' + tono}>
          <div className="estadotexto"><span className="estadonivel">{{ rojo: 'Requiere atención', verde: 'Sin riesgos altos' }[tono] || (loading ? 'Cargando' : 'Sin datos')}</span><h2>{resumen[0]}</h2><p>{resumen[1]}</p>
            <button type="button" className="botonprincipal" onClick={irAFactores ? reviewFactors : () => go('live', 'alertas')}>
              {irAFactores ? 'Ver qué aumenta el riesgo' : 'Revisar alertas'} <ArrowRight size={19} aria-hidden="true"/></button></div>
          <div className="estadocontexto"><ContextoObra plan={plan} oscuro tareasMax={3}/></div>
        </div>
      </> },
      { id: 'zonas', titulo: 'Zonas con más riesgo', ayuda: 'Pulsa una zona para saber qué aumenta su riesgo.',
        extra: <label className="campohora">Hora<select value={hour} onChange={e=>setHour(Number(e.target.value))}>
          {hours.map(h=><option key={h} value={h}>{h}:00</option>)}</select></label>,
        contenido: <>
          {!zones.length && (loading ? <Estado tono="cargando" titulo="Cargando zonas"/> : <Estado titulo="No hay zonas disponibles">{planPending ? 'Estamos esperando el plan de la empresa.' : 'Revisa que la obra tenga un plan cargado.'}</Estado>)}
          <ul className="zonas">{ranking.slice(0, 4).map(z => <li key={z.id}><button type="button" disabled={!z.cell} onClick={() => openRisk(z.id, hour)}>
            <strong className="zonatexto">{z.nombre}</strong><Nivel indice={z.cell?.indice}/><ArrowRight className="flecha" size={18} aria-hidden="true"/></button></li>)}</ul>
          {zones.length > 4 && <button type="button" className="enlace" onClick={() => go('risk')}>Ver las {zones.length} zonas en el mapa</button>}
          <RiskGuide zones={zones} hour={hour}/>
          {changes.length > 0 && <RiskComparison before={changes[changes.length - 1].before}
            after={changes[changes.length - 1].after} label="Último cambio recibido"/>}</> },
      { id: 'peligros', titulo: 'Peligros del día', ayuda: 'Sillas o escaleras que la cámara vio en una zona. Cada registro se guarda 24 horas y permite abrir una simulación ilustrativa.',
        extra: peligros.escenas.length > 0 && <button type="button" className="secondary" onClick={() => descargarCsv('peligros-' + (fecha || 'del-dia') + '.csv', escenasCsv(peligros.escenas))}><Download size={17} aria-hidden="true"/> Descargar para Excel</button>,
        contenido: <PeligrosDelDia escenas={peligros.escenas} error={peligros.error} connected={connected} onVer={setVerEscena}/> },
      { id: 'cierre', titulo: 'Cierra la jornada', contenido: <div className="cierre">
        <div><span className="icono" aria-hidden="true"><Scale size={28}/></span><h3>Propuesta</h3>
          <p>{recommendation ? estadoRecomendacion[recommendation.estado] || recommendation.estado : 'Aún no hay una propuesta.'}</p>
          <button type="button" className="secondary" onClick={() => go('scenarios', recommendation ? 'decidir' : undefined)}>{recommendation?.estado === 'borrador' ? 'Revisar y decidir' : 'Ir a Escenarios'}</button></div>
        <div><span className="icono" aria-hidden="true"><FileText size={28}/></span><h3>Reporte diario</h3><p>Resumen listo para imprimir.</p>
          <button type="button" className="secondary" aria-haspopup="dialog" onClick={() => setReportOpen(true)}>Ver reporte</button></div></div> }
    ]}/>

    <UiDialog open={reportOpen} onClose={() => setReportOpen(false)} title="Reporte diario" className="reportdialog">
      <p>Resumen de la jornada{fecha ? ' del ' + fecha.split('-').reverse().join('-') : ''}. El documento impreso incluye además el riesgo de cada zona, hora por hora.</p>
      <div className="reportactions"><button type="button" className="botonprincipal" onClick={() => window.print()}><Printer size={18} aria-hidden="true"/> Imprimir reporte</button>
        <button type="button" disabled={!peligros.escenas.length} onClick={() => descargarCsv('peligros-' + (fecha || 'del-dia') + '.csv', escenasCsv(peligros.escenas))}><Download size={18} aria-hidden="true"/> Descargar peligros para Excel</button></div>
      <section className="dailyoverview" aria-label="Resumen del reporte">
      <h3>Alertas recibidas por zona</h3>
      <DailyZones zones={zones} alerts={dailyAlerts} fecha={fecha} scenes={scenes}/>
      {scenes.state === 'ready' && <p>{cuenta(scenes.items.length, 'peligro registrado', 'peligros registrados')} en la fecha.</p>}
      {scenes.state === 'loading' && <p>Cargando los peligros registrados…</p>}
      {scenes.state === 'ready' && scenes.items.map(s => <div className="dailyrecurrence" key={s.id}>
        <span>{s.zona} · {ESTADOS[s.estado] || s.estado || 'Sin estado'} · {nombrePeligros(s)}</span>
        {s.id && <SceneButton alert={{ escena_id: s.id, zona: s.zona }} changes={changes}/>}
      </div>)}
    </section></UiDialog>
    <DailyReport obra={obra} fecha={fecha} zones={zones} cells={cells} alerts={alerts} reviews={reviews} scenes={scenes} escenas={peligros.escenas}/>
    {verEscena && <VerSimulacion escenaId={verEscena} onClose={() => { setVerEscena(null); peligros.reload(); }}
      onEstado={(estado) => {
        peligros.reload();
        const alerta = alerts.find(a => a.escena_id === verEscena);
        if (estado === 'falso_positivo' && alerta && reviews) reviews.save(alerta.id, 'descartada');
      }}/>}
  </section>;
}
