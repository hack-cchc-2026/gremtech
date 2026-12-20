import React, { useEffect, useState } from 'react';
import { api } from './backend';
import { Ban, ChevronDown, CirclePlay, FileText, Minus, TrendingDown, TriangleAlert } from 'lucide-react';
import { VerSimulacion } from './SimulacionEscena';
import { escenaDeAlerta, patchEscena } from './escenas';
import ReporteHallazgo from './ReporteHallazgo';
import { getEmpresaActual } from './empresaScope.js';
import { errorAmable, significadoAlerta } from './mensajes.js';
import { InfoHelp } from './UiHelp';
import { alertLevel } from './pendientes.js';

function readReviews(key) {
  try { return JSON.parse(localStorage.getItem(key) || '{}') || {}; }
  catch { return {}; }
}

// Marcas por alerta guardadas en este navegador. `tipo`: «criterio» (evaluación) o «vistas» (alertas abiertas).
export function useAlertReviews(obra, fecha, tipo = 'criterio') {
  const empresa = getEmpresaActual();
  const key = 'gremtech:' + tipo + ':' + JSON.stringify(empresa
    ? [empresa, obra, fecha || 'sin-fecha'] : [obra, fecha || 'sin-fecha']);
  const [stored, setStored] = useState(() => ({ key, values: readReviews(key) }));
  const [persistent, setPersistent] = useState(true);
  useEffect(() => {
    setStored({ key, values: readReviews(key) });
    const sync = event => { if (event.key === key) setStored({ key, values: readReviews(key) }); };
    window.addEventListener('storage', sync);
    return () => window.removeEventListener('storage', sync);
  }, [key]);
  const values = stored.key === key ? stored.values : {};
  function save(id, level) {
    const next = { ...values, [id]: level };
    if (!level) delete next[id];
    setStored({ key, values: next });
    try { localStorage.setItem(key, JSON.stringify(next)); setPersistent(true); }
    catch { setPersistent(false); }
  }
  return { values, save, persistent };
}

const RESPONSABLES = { supervisor: 'Supervisor', prevencionista: 'Prevencionista' };
const ORIGEN_NORMATIVA = { rag: 'Medidas textuales de los documentos normativos (RAG).', palabras: 'Artículos encontrados por palabras clave.' };

/** Plan de acción que trae la alerta desde el backend: pasos fijos por tipo y normativa citada, nada inventado aquí. */
export function PlanAccion({ plan }) {
  if (!plan || !Array.isArray(plan.pasos) || !plan.pasos.length) return null;
  const normativa = Array.isArray(plan.normativa) ? plan.normativa : [];
  return <details className="reviewdetails reviewplan">
    <summary>Plan de acción · {RESPONSABLES[plan.responsable] || plan.responsable || 'Supervisor'}, {plan.plazo || 'durante el turno'} <ChevronDown size={15} aria-hidden="true"/></summary>
    <ol className="planpasos">{plan.pasos.map((paso, i) => <li key={i}>{paso}</li>)}</ol>
    {normativa.length > 0 ? <div className="plannormativa">
      <p className="reviewnote">{ORIGEN_NORMATIVA[plan.origen_normativa] || 'Normativa relacionada.'}</p>
      <ul>{normativa.map((c, i) => <li key={i}><b>{c.fuente}{c.referencia ? ' · ' + c.referencia : ''}</b><span>{c.fragmento}</span></li>)}</ul>
    </div> : <p className="reviewnote">Sin normativa encontrada para este caso.</p>}
  </details>;
}

export function AlertReview({ alert, reviews, escenas = [] }) {
  const escenaId = escenaDeAlerta(alert, escenas);
  const [reason, setReason] = useState('');
  const [discarding, setDiscarding] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [viendo, setViendo] = useState(false);
  const [feedback, setFeedback] = useState('');
  const [reporte, setReporte] = useState(false);
  const level = alertLevel(alert, reviews);
  const manual = Boolean(reviews.values[alert.id]);
  function assess(value) {
    setError(''); setDiscarding(false); reviews.save(alert.id, value);
    setFeedback(value ? 'Evaluación guardada en este navegador: riesgo ' + value + '.' : 'Volviste a la evaluación del sistema.');
  }
  async function discard(event) {
    event.preventDefault();
    if (!reason.trim() || busy) return;
    setBusy(true); setError('');
    try {
      let hecho = false;
      if (alert.escena_id) {
        // En una alerta de escena el falso positivo se marca en la escena, que marca también la alerta.
        try { await patchEscena(alert.escena_id, 'falso_positivo', reason.trim()); hecho = true; }
        catch (e) { if (!String(e.message).includes('404')) throw e; /* la escena ya se borró (24 h): se marca solo la alerta */ }
      }
      if (!hecho) await api('/alertas/' + encodeURIComponent(alert.id) + '/falso-positivo', {
        method: 'POST', body: JSON.stringify({ motivo: reason.trim() })
      });
      reviews.save(alert.id, 'descartada'); setDiscarding(false); setFeedback('Alerta descartada. El motivo quedó registrado en el sistema.');
    } catch (e) { setError('La alerta no se descartó. ' + errorAmable(e.message)); }
    finally { setBusy(false); }
  }
  const labels = { alto: 'Alto', medio: 'Medio', bajo: 'Bajo', descartada: 'Descartada', 'sin dato': 'Sin dato' };
  const Icono = { alto: TriangleAlert, medio: Minus, bajo: TrendingDown, descartada: Ban }[level];
  const significado = significadoAlerta[alert.codigo];
  return <div className={'reviewalert review-' + level.replaceAll(' ', '-')}>
    <div className="reviewalerthead"><div><strong title={'Aviso ' + alert.id}>{alert.mensaje}</strong>
      <small>Zona {alert.zona}{alert.ts ? ' · ' + alert.ts.slice(11, 16) + ' h' : ''}</small></div>
      <span className="reviewlevel">{Icono && <Icono size={16} aria-hidden="true"/>}{labels[level]}</span></div>
    {alert.es_ejemplo && <span className="etiquetaejemplo">Alerta de ejemplo</span>}
    {significado && <p className="reviewmeaning">{significado}</p>}
    {level !== 'descartada' && <PlanAccion plan={alert.plan_accion}/>}
    {(manual || level === 'descartada') && <p className="reviewsource">{level === 'descartada' ? 'Descartada: no requiere atención.' + (alert.motivo_falso_positivo ? ' Motivo: ' + alert.motivo_falso_positivo : '')
      : 'Evaluada por ti. El sistema la clasificó con severidad ' + (alert.severidad || 'sin dato') + '.'}</p>}
    <div className="reviewtools">
      {escenaId && <button type="button" className="verSimulacion" onClick={() => setViendo(true)}><CirclePlay size={17} aria-hidden="true"/> Ver simulación</button>}
      <button type="button" className="verSimulacion" onClick={() => setReporte(true)}><FileText size={17} aria-hidden="true"/> Reporte de hallazgo</button>
    </div>
    {reporte && <ReporteHallazgo alert={alert} sceneId={escenaId} linked={Boolean(alert.escena_id)}
      review={reviews.values[alert.id]} onClose={() => setReporte(false)}/>}
    {viendo && <VerSimulacion escenaId={escenaId} onClose={() => setViendo(false)}
      onEstado={estado => { if (estado === 'falso_positivo' && alert.escena_id) reviews.save(alert.id, 'descartada'); }}/>}
    {level !== 'descartada' &&
      <div className="reviewdetails"><p className="reviewpregunta">¿Qué tan grave es? <InfoHelp label="Al evaluar una alerta">«Riesgo alto» y «Riesgo bajo» se guardan solo en este navegador y cambian el conteo de alertas altas del inicio. «Descartar» guarda el motivo en el sistema de la obra.</InfoHelp></p>
        <div className="reviewchoices">
          <button type="button" aria-pressed={manual && level === 'alto'} onClick={()=>assess('alto')}><TriangleAlert size={18} aria-hidden="true"/>Riesgo alto</button>
          <button type="button" aria-pressed={manual && level === 'bajo'} onClick={()=>assess('bajo')}><TrendingDown size={18} aria-hidden="true"/>Riesgo bajo</button>
          <button type="button" onClick={()=>setDiscarding(!discarding)} aria-expanded={discarding}><Ban size={18} aria-hidden="true"/>Descartar</button>
        </div>
        {discarding && <form className="discardform" onSubmit={discard}>
          <label>¿Por qué es una falsa alarma?<textarea required value={reason} onChange={e=>setReason(e.target.value)} /></label>
          <button type="submit" disabled={busy || !reason.trim()}>{busy ? 'Guardando…' : 'Confirmar descarte'}</button>
        </form>}
        {manual && <button className="resetreview" type="button" onClick={()=>assess(null)}>Volver a la evaluación del sistema</button>}
        {error && <p className="reviewerror" role="alert">{error}</p>}
        {!reviews.persistent && <p className="reviewerror" role="status">El navegador no permite guardar. Tu evaluación se perderá al cerrar esta página.</p>}
      </div>}
    {feedback && <p className="reviewfeedback" role="status">{feedback}</p>}
  </div>;
}
