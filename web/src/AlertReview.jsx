import React, { useEffect, useState } from 'react';
import { api } from './backend';
import { SceneButton } from './SceneViewer';
import { ChevronDown } from 'lucide-react';

function readReviews(key) {
  try { return JSON.parse(localStorage.getItem(key) || '{}') || {}; }
  catch { return {}; }
}

export function useAlertReviews(obra, fecha) {
  const key = 'gremtech:criterio:' + JSON.stringify([obra, fecha || 'sin-fecha']);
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

export function AlertReview({ alert, reviews, changes = [] }) {
  const [reason, setReason] = useState('');
  const [discarding, setDiscarding] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const level = alertLevel(alert, reviews);
  const manual = Boolean(reviews.values[alert.id]);
  function assess(value) {
    setError(''); setDiscarding(false); reviews.save(alert.id, value);
  }
  async function discard(event) {
    event.preventDefault();
    if (!reason.trim() || busy) return;
    setBusy(true); setError('');
    try {
      await api('/alertas/' + encodeURIComponent(alert.id) + '/falso-positivo', {
        method: 'POST', body: JSON.stringify({ motivo: reason.trim() })
      });
      reviews.save(alert.id, 'descartada'); setDiscarding(false);
    } catch (e) { setError('No se pudo descartar la alerta. ' + e.message); }
    finally { setBusy(false); }
  }
  const labels = { alto: 'Alto', medio: 'Medio', bajo: 'Bajo', descartada: 'Descartada', 'sin dato': 'Sin dato' };
  return <div className={'reviewalert review-' + level.replaceAll(' ', '-')}>
    <div className="reviewalerthead"><div><strong>{alert.mensaje}</strong>
      <small>{alert.zona} · {manual && level !== 'descartada' ? 'Criterio local · Sistema: ' + (alert.severidad || 'sin dato') : 'Alerta ' + alert.id}</small></div>
      <span className="reviewlevel" title={manual ? 'Evaluación del prevencionista' : 'Severidad del sistema'}>{labels[level]}</span></div>
    <SceneButton alert={alert} changes={changes}/>
    {level === 'descartada' ? <p className="reviewnote">Alerta descartada como falso positivo.{alert.motivo_falso_positivo ? ' ' + alert.motivo_falso_positivo : ''}</p> :
      <details className="reviewdetails"><summary>Evaluar alerta <ChevronDown size={15} aria-hidden="true"/></summary>
        <p className="reviewnote">Selecciona el riesgo según tu criterio. Alto y bajo se guardan en este navegador.</p>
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
  </div>;
}
