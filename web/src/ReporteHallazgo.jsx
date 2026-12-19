import React, { useEffect, useState } from 'react';
import { Download } from 'lucide-react';
import { UiDialog } from './UiHelp';
import { getEscena } from './escenas';
import { reportFields, reportText } from './reporteData.js';
import './reporte-hallazgo.css';
import { originLabel } from './dataOrigin.js';
import { errorAmable } from './mensajes.js';

export default function ReporteHallazgo({ alert, sceneId, linked, review, onClose }) {
  const [scene, setScene] = useState(null);
  const [loading, setLoading] = useState(Boolean(sceneId));
  const [error, setError] = useState('');
  const [elapsed, setElapsed] = useState(null);
  const [action, setAction] = useState('');
  useEffect(() => {
    let active = true;
    const start = performance.now();
    async function prepare() {
      try {
        if (sceneId) {
          const result = await getEscena(sceneId);
          if (active) setScene(result);
        }
      } catch (e) {
        if (active) setError('No pudimos consultar el peligro asociado. El reporte conserva los datos de la alerta. ' + errorAmable(e.message));
      } finally {
        if (active) { setLoading(false); setElapsed(Math.max(0, Math.round(performance.now() - start))); }
      }
    }
    prepare();
    return () => { active = false; };
  }, [sceneId]);
  const fields = reportFields(alert, scene, sceneId, linked, review, action);
  const example = alert.es_ejemplo === true || scene?.es_ejemplo === true ? true
    : alert.es_ejemplo === false ? false : null;
  function download() {
    const url = URL.createObjectURL(new Blob([reportText(fields, example, elapsed)], { type: 'text/plain;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url; a.download = 'hallazgo-' + String(alert.id || 'alerta').replace(/[^a-zA-Z0-9_-]/g, '_') + '.txt';
    document.body.appendChild(a); a.click(); a.remove(); setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
  return <UiDialog open onClose={onClose} title="Reporte de hallazgo" className="findingdialog">
    <p className="datasourcelabel">{originLabel(example)}</p>
    <p>Resumen de la alerta, listo para descargar y compartir. Puedes anotar qué hiciste. Esa nota solo queda en el archivo descargado.</p>
    {error && <p role="status" className="findingwarning">{error}</p>}
    <dl className="findingfields">{fields.slice(0, -1).map(([label, value]) => <div key={label}>
      <dt>{label}</dt><dd>{loading && label.includes('escena') ? 'Consultando…' : value}</dd>
    </div>)}</dl>
    <label>¿Qué acción tomaste?
      <textarea value={action} onChange={e => setAction(e.target.value)} placeholder="Describe la acción realizada, si corresponde."/>
    </label>
    <p role="status">{elapsed === null ? 'Preparando reporte…' : 'Reporte listo. Se preparó en ' + elapsed + ' ms.'}</p>
    <div className="reportactions"><button type="button" disabled={elapsed === null} onClick={download}>
      <Download size={17} aria-hidden="true"/> Descargar reporte (.txt)</button></div>
  </UiDialog>;
}
