import React, { useState } from 'react';
import { InfoHelp } from './UiHelp';
import { factoresDe } from './mensajes.js';
import './risk-guide.css';

const format = (n, digits = 2) => n.toLocaleString('es-CL', { maximumFractionDigits: digits });
const percent = n => format(n * 100, 3) + '%';

export function Umbrales() {
  return <div className="riskguidebands" aria-label="Niveles del índice de riesgo">
    <span className="riskguide-low">Bajo · menos de 1,5</span>
    <span className="riskguide-medium">Medio · 1,5 a menos de 3</span>
    <span className="riskguide-high">Alto · desde 3</span>
  </div>;
}

export default function RiskGuide({ zones, hour }) {
  const [selected, setSelected] = useState('');
  const available = zones.filter(z => Number.isFinite(z.cell?.indice));
  const zone = available.find(z => z.id === selected) ||
    [...available].sort((a, b) => b.cell.indice - a.cell.indice)[0];
  const cell = zone?.cell;
  const contributions = factoresDe(cell);

  return <div className="riskguide">
    <details>
      <summary>¿Cómo se calcula el riesgo?</summary>
      <Umbrales/>
      <p>El índice compara cada zona y hora con una referencia de 5 personas trabajando sin factores adicionales (índice 1). Un índice mayor indica mayor riesgo relativo de caídas o golpes.</p>
      <p>Los límites entre bajo, medio y alto son orientativos. Un índice bajo o cero no garantiza que la zona sea segura.</p>
      {zone ? <>
        <label className="riskguideselect">Revisar una zona a las {hour}:00
          <select value={zone.id} onChange={e => setSelected(e.target.value)}>
            {available.map(z => <option key={z.id} value={z.id}>{z.id} · {z.nombre}</option>)}
          </select>
        </label>
        <div className="riskguidemetrics">
          <div><span>Índice relativo <InfoHelp label="Índice relativo">Un valor de 2 indica el doble del riesgo de referencia del modelo. No equivale a una probabilidad del 2%.</InfoHelp></span><strong>{format(cell.indice)}</strong></div>
          {Number.isFinite(cell.personas) && <div><span>Personas estimadas</span><strong>{format(cell.personas, 0)}</strong></div>}
          {Number.isFinite(cell.prob) && <div><span>Probabilidad de incidente <InfoHelp label="Probabilidad">Estimación del motor para esta zona y hora. No indica que el incidente vaya a ocurrir.</InfoHelp></span><strong>{percent(cell.prob)}</strong></div>}
        </div>
        {(Number.isFinite(cell.prob_caida) || Number.isFinite(cell.prob_golpe)) && <p className="riskguideprob">
          {Number.isFinite(cell.prob_caida) && <>Caída: {percent(cell.prob_caida)} </>}
          {Number.isFinite(cell.prob_golpe) && <> · Golpe: {percent(cell.prob_golpe)}</>}
        </p>}
        <h3>Qué aumenta el riesgo</h3>
        {contributions.length ? <ul className="riskguidefactors">{contributions.map(f =>
          <li key={f.clave}><div><strong>{f.nombre}</strong><span>{f.consejo}</span></div><b>{percent(f.valor)}</b></li>)}</ul> : <p>No hay factores adicionales informados para esta zona y hora.</p>}
        <p>Los porcentajes muestran cuánto aporta cada factor al riesgo estimado. El resto corresponde al riesgo base. Las probabilidades son estimaciones del modelo.</p>
      </> : <p role="status">Aún no hay mediciones para esta hora.</p>}
    </details>
  </div>;
}
