import React, { useState } from 'react';
import { scenarioPoints } from './scenarioPoints.js';
import { InfoHelp } from './UiHelp';
import './risk-delay-chart.css';
import { originLabel } from './dataOrigin.js';

const num = (n, digits = 3) => n.toLocaleString('es-CL', { maximumFractionDigits: digits });
const pct = n => num(n * 100) + '%';
function axisCeiling(value) {
  const step = Math.max(value, .00001) / 4;
  const power = 10 ** Math.floor(Math.log10(step));
  const nice = [1, 2, 2.5, 5, 10].find(n => n * power >= step) || 10;
  return nice * power * 4;
}

export default function RiskDelayChart({ recommendations = [], current }) {
  const points = scenarioPoints(recommendations);
  const [selectedId, setSelectedId] = useState('');
  const selected = points.find(p => p.id === selectedId) ||
    points.find(p => p.id === current?.id) || points[0];
  const width = 600, height = 280, left = 80, right = 24, top = 22, bottom = 55;
  const plotW = width - left - right, plotH = height - top - bottom;
  const maxDelay = axisCeiling(Math.max(1, ...points.map(p => p.delay)));
  const maxRisk = Math.min(1, axisCeiling(Math.max(.00001, ...points.map(p => p.risk)) * 1.1));
  const x = n => left + n / maxDelay * plotW;
  const y = n => top + plotH - n / maxRisk * plotH;
  return <article className="riskdelay" aria-labelledby="riskdelay-title">
    <h2 id="riskdelay-title">Riesgo versus atraso</h2>
    <p>Compara el riesgo estimado de la jornada y el atraso de las recomendaciones recibidas. Selecciona una opción para ver sus valores.</p>
    <p className="uisource">Origen · recomendaciones recibidas del backend. <InfoHelp label="Riesgo y atraso">El riesgo es una probabilidad estimada por el motor. El atraso son las horas adicionales respecto al plan base.</InfoHelp></p>
    {!points.length ? <p role="status">Aún no hay recomendaciones con riesgo y atraso disponibles.</p> : <>
      {points.some(p => p.example === true) && <p className="datasourcelabel">Incluye datos marcados como ejemplo.</p>}
      <svg viewBox={'0 0 ' + width + ' ' + height} role="img" aria-label="Gráfico de riesgo estimado frente a horas de atraso. Los valores también están en la lista inferior.">
        {Array.from({ length: 5 }, (_, i) => {
          const risk = maxRisk * i / 4, delay = maxDelay * i / 4;
          return <g key={i}>
            <line x1={left} x2={width-right} y1={y(risk)} y2={y(risk)} className="chartgrid"/>
            <text x={left-9} y={y(risk)+4} textAnchor="end">{pct(risk)}</text>
            <text x={x(delay)} y={height-bottom+19} textAnchor="middle">{num(delay, 2)}</text>
          </g>;
        })}
        <path d={'M '+left+' '+top+' V '+(height-bottom)+' H '+(width-right)} className="chartaxis"/>
        <text x={left+plotW/2} y={height-7} textAnchor="middle">Atraso (horas)</text>
        <text x="12" y="13">Riesgo (%)</text>
        {points.map(p => <circle key={p.id} cx={x(p.delay)} cy={y(p.risk)} r={p.id === selected?.id ? 8 : 6}
          className={p.id === selected?.id ? 'chartpoint selected' : 'chartpoint'}
          onClick={() => setSelectedId(p.id)}/>)}
      </svg>
      <div className="chartchoices" aria-label="Seleccionar recomendación">
        {points.map(p => <button type="button" key={p.id} aria-pressed={p.id === selected?.id} onClick={() => setSelectedId(p.id)}>
          {p.id} · {p.name} · {num(p.delay, 2)} h · {pct(p.risk)}
        </button>)}
      </div>
      {selected && <div className="chartdetail" role="status">
        <strong>{selected.id} · {selected.name}</strong>
        <span className="datasourcelabel">{originLabel(selected.example)}</span>
        <span>Riesgo {pct(selected.risk)} · Atraso {num(selected.delay, 2)} h</span>
        {selected.interval?.length === 2 && selected.interval.every(n => Number.isFinite(n) && n >= 0 && n <= 1) &&
          <span>IC 95% · {pct(selected.interval[0])} a {pct(selected.interval[1])}</span>}
      </div>}
      {points.length > 1 && new Set(points.map(p => p.risk + '#' + p.delay)).size === 1 &&
        <p className="riskdelaynote">Las recomendaciones recibidas coinciden en riesgo y atraso.</p>}
      <p className="riskdelaynote">Cada punto corresponde a una recomendación guardada. Las ejecuciones pueden tener condiciones distintas. La API actual entrega el escenario elegido de cada ejecución.</p>
    </>}
  </article>;
}
