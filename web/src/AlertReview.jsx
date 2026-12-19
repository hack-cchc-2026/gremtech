import React, { useEffect, useState } from 'react';
import { api } from './backend';
import { ChevronDown } from 'lucide-react';
import { VerSimulacion } from './SimulacionEscena';
import { escenaDeAlerta, patchEscena } from './escenas';
import ReporteHallazgo from './ReporteHallazgo';
import { getEmpresaActual } from './empresaScope.js';

function readReviews(key) {
  try { return JSON.parse(localStorage.getItem(key) || '{}') || {}; }
  catch { return {}; }
}

export function useAlertReviews(obra, fecha) {
  const empresa = getEmpresaActual();
  const key = 'gremtech:criterio:' + JSON.stringify(empresa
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

export function alertLevel(alert, reviews) {
  if (alert.falso_positivo || reviews.values[alert.id] === 'descartada') return 'descartada';
  if (reviews.values[alert.id]) return reviews.values[alert.id];
  return ({ alta: 'alto', media: 'medio', baja: 'bajo' })[alert.severidad?.toLowerCase()] || 'sin dato';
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
    setFeedback(value ? 'Evaluación ' + value + ' aplicada en este navegador.' : 'Se restauró el criterio del sistema.');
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
      reviews.save(alert.id, 'descartada'); setDiscarding(false); setFeedback('Descarte registrado en el backend.');
    } catch (e) { setError('No se pudo descartar la alerta. ' + e.message); }
    finally { setBusy(false); }
  }
  const labels = { alto: 'Alto', medio: 'Medio', bajo: 'Bajo', descartada: 'Descartada', 'sin dato': 'Sin dato' };
  return <div className={'reviewalert review-' + level.replaceAll(' ', '-')}>
    <div className="reviewalerthead"><div><strong>{alert.mensaje}</strong>
      {alert.es_ejemplo && <span className="datasourcelabel">Alerta de ejemplo</span>}
      <small>{alert.zona} · {manual && level !== 'descartada' ? 'Criterio local · Sistema: ' + (alert.severidad || 'sin dato') : 'Alerta ' + alert.id}</small></div>
      <span className="reviewlevel" title={manual ? 'Evaluación del prevencionista' : 'Severidad del sistema'}>{labels[level]}</span></div>
    {level !== 'descartada' && <PlanAccion plan={alert.plan_accion}/>}
    {escenaId && <button type="button" className="verSimulacion" onClick={() => setViendo(true)}>Ver simulación</button>}
    <button type="button" className="verSimulacion" onClick={() => setReporte(true)}>Reporte de hallazgo</button>
    {reporte && <ReporteHallazgo alert={alert} sceneId={escenaId} linked={Boolean(alert.escena_id)}
      review={reviews.values[alert.id]} onClose={() => setReporte(false)}/>}
    {viendo && <VerSimulacion escenaId={escenaId} onClose={() => setViendo(false)}
      onEstado={estado => { if (estado === 'falso_positivo' && alert.escena_id) reviews.save(alert.id, 'descartada'); }}/>}
    {level === 'descartada' ? <p className="reviewnote">Alerta descartada como falso positivo.{alert.motivo_falso_positivo ? ' ' + alert.motivo_falso_positivo : ''}</p> :
      <details className="reviewdetails"><summary>Evaluar alerta <ChevronDown size={15} aria-hidden="true"/></summary>
        <p className="reviewnote">Revisa el aviso y clasifica el riesgo según tu criterio. Alto y bajo se guardan solo en este navegador y ajustan el conteo local de alertas altas.</p>
        <ul className="reviewexplanations"><li><b>Alto</b> · Prioriza la revisión en terreno.</li><li><b>Bajo</b> · Registra tu evaluación local.</li><li><b>Descartar</b> · Marca un falso positivo con un motivo enviado al backend.</li></ul>
        <div className="reviewchoices">
          {['alto', 'bajo'].map(value => <button key={value} type="button" aria-pressed={manual && level === value} onClick={()=>assess(value)}>{labels[value]}</button>)}
          <button type="button" onClick={()=>setDiscarding(!discarding)} aria-expanded={discarding}>Descartar</button>
        </div>
        {manual && <button className="resetreview" type="button" onClick={()=>assess(null)}>Restaurar criterio del sistema</button>}
        {discarding && <form className="discardform" onSubmit={discard}>
          <label>Motivo del descarte<textarea required value={reason} onChange={e=>setReason(e.target.value)} /></label>
          <button type="submit" disabled={busy || !reason.trim()}>{busy ? 'Guardando…' : 'Confirmar descarte'}</button>
        </form>}
        {error && <p className="reviewerror" role="alert">{error}</p>}
        {!reviews.persistent && <p className="reviewerror" role="status">El navegador no permite guardar. La evaluación durará esta sesión.</p>}
      </details>}
    {feedback && <p className="reviewfeedback" role="status">{feedback}</p>}
  </div>;
}
