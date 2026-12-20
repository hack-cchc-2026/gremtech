import React, { useState } from 'react';
import { currentPlanPoint, scenarioPoints } from './scenarioPoints.js';
import { Estado } from './Guia';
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
  const base = currentPlanPoint(selected);
  const width = 600, height = 280, left = 80, right = 24, top = 22, bottom = 55;
  const plotW = width - left - right, plotH = height - top - bottom;
  const maxDelay = axisCeiling(Math.max(1, ...points.map(p => p.delay)));
  const maxRisk = Math.min(1, axisCeiling(Math.max(.00001, base?.risk || 0, ...points.map(p => p.risk)) * 1.1));
  const x = n => left + n / maxDelay * plotW;
  const y = n => top + plotH - n / maxRisk * plotH;
  return <div className="riskdelay">
    {!points.length ? <Estado titulo="Todavía no hay opciones para comparar">Genera una recomendación en la pantalla anterior.</Estado> : <>
      {points.some(p => p.example === true) && <p className="datasourcelabel">Incluye datos marcados como ejemplo.</p>}
      <div className="riskdelaycuerpo"><svg viewBox={'0 0 ' + width + ' ' + height} role="img" aria-label="Gráfico de riesgo estimado frente a horas de atraso. Los valores también están en la lista inferior.">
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
        {base && <g className="chartbase">
          <line x1={x(base.delay)} y1={y(base.risk)} x2={x(selected.delay)} y2={y(selected.risk)} className="chartbaselink"/>
          <circle cx={x(base.delay)} cy={y(base.risk)} r="7" className="chartbasepoint"/>
          <text x={x(base.delay)+12} y={y(base.risk)-8}>Plan actual</text>
        </g>}
        {points.map(p => <circle key={p.id} cx={x(p.delay)} cy={y(p.risk)} r={p.id === selected?.id ? 8 : 6}
          className={p.id === selected?.id ? 'chartpoint selected' : 'chartpoint'}
          onClick={() => setSelectedId(p.id)}/>)}
      </svg>
      <div className="chartchoices" aria-label="Seleccionar recomendación">
        {points.map(p => <button type="button" key={p.id} aria-pressed={p.id === selected?.id} onClick={() => setSelectedId(p.id)}>
          <strong>{p.name}</strong><small>Riesgo {pct(p.risk)} · Atraso {num(p.delay, 2)} h · {p.id}</small>
        </button>)}
      </div></div>
      {base && <p className="chartbaselegend"><span aria-hidden="true" className="chartbaseswatch"/>
        Plan actual {pct(base.risk)} → opción elegida {pct(selected.risk)}: baja {num(base.reduction, 1)} % con {num(selected.delay, 2)} h de atraso.</p>}
      {selected && <details className="masdetalle"><summary>Más sobre la opción elegida</summary><div className="chartdetail" role="status">
        <strong>{selected.id} · {selected.name}</strong>
        <span className="datasourcelabel">{originLabel(selected.example)}</span>
        <span>Riesgo {pct(selected.risk)} · Atraso {num(selected.delay, 2)} h</span>
        {selected.interval?.length === 2 && selected.interval.every(n => Number.isFinite(n) && n >= 0 && n <= 1) &&
          <span>Rango estimado del riesgo: {pct(selected.interval[0])} a {pct(selected.interval[1])}</span>}
      </div>
      <p className="riskdelaynote">Cada una se calculó con las condiciones de su momento: pueden no ser directamente comparables.</p></details>}
      {points.length > 1 && new Set(points.map(p => p.risk + '#' + p.delay)).size === 1 &&
        <p className="riskdelaynote">Las recomendaciones recibidas coinciden en riesgo y atraso.</p>}
    </>}
  </div>;
}
