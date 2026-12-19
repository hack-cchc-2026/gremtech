import React, { useEffect, useState } from 'react';
import { Camera, ClipboardList, Map, Users } from 'lucide-react';
import areaExample from '../../docs/ejemplos/area.json';
import riskExample from '../../docs/ejemplos/simular_respuesta.json';
import CensoredCamera from './CensoredCamera';
import { areaHour, areaZones, areaRisk, areaHazardName } from './areaData';
import './obra-desde-arriba.css';

const number = n => Number.isFinite(n) ? n.toLocaleString('es-CL', { maximumFractionDigits: 2 }) : '—';

export default function ObraDesdeArriba({ area, receivedAt, cells, zones, connected, instruction, onLive, allowFallbackExample = true }) {
  const [mode, setMode] = useState('auto');
  const [selected, setSelected] = useState('');
  const [now, setNow] = useState(Date.now);
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 5000); return () => clearInterval(timer); }, []);
  const example = mode === 'example' || (mode === 'auto' && !area && allowFallbackExample);
  const observation = example ? areaExample : area;
  const rows = areaZones(observation, zones, example ? riskExample.celdas : cells);
  const current = rows.find(z => z.id === selected) || rows.find(z => z.observation?.detalle_suficiente === false) || rows.find(z => z.observation) || rows[0];
  const fresh = !example && connected && receivedAt && now - receivedAt < 15000;
  const inspect = instruction?.accion === 'inspeccionar' ? instruction : null;
  const hour = areaHour(observation?.ts);
  return <section className="areaview" aria-labelledby="area-title">
    <header className="areaheading"><div><p className="areaeyebrow">Monitoreo de obra</p><h1 id="area-title">Obra desde arriba</h1>
      <p>Selecciona una zona para revisar lo observado y decidir si requiere inspección.</p></div>
      <label className="areamode">Fuente de datos<select value={mode} onChange={e => { setMode(e.target.value); setSelected(''); }}>
        <option value="auto">Automática</option><option value="example">Ejemplo del contrato</option>
      </select></label></header>
    <p className="areastatus" role="status">{example ? 'Datos de ejemplo · esquema ilustrativo' : !area ? 'Sin observación de área recibida' : fresh ? 'Observación recibida por WebSocket' : 'Última observación disponible · conexión o actualización pendiente'}
      {observation?.ts && <> · {observation.ts.replace('T', ' ').slice(0, 19)}</>}{observation?.camara && <> · {observation.camara}</>}</p>
    <div className="arealayout"><article className="areamap"><h2><Map size={19} aria-hidden="true"/> Zonas de la obra</h2>
      <p>Esquema de zonas. La posición de las tarjetas es ilustrativa. El color corresponde al índice del motor {example ? 'de ejemplo' : 'para la hora observada'}.</p>
      <div className="areagrid">{rows.map(z => {
        const level = areaRisk(z.cell?.indice);
        return <button key={z.id} type="button" className={'areazone ' + (z.cell ? level.toLowerCase() : 'unknown')}
          aria-pressed={current?.id === z.id} onClick={() => setSelected(z.id)}>
          <strong>{z.id} · {z.name}</strong><span>{z.observation && Number.isFinite(z.observation.personas) ? z.observation.personas + ' personas' : 'Sin observación'}</span>
          <small>{z.cell ? 'Riesgo ' + level.toLowerCase() + ' · ' + number(z.cell.indice) : level}</small>
        </button>;
      })}</div>
      {!rows.length && <p>No hay zonas disponibles en el plan.</p>}
    </article>
    <article className="areadetail"><h2><Users size={19} aria-hidden="true"/> {current ? 'Detalle · ' + current.id : 'Detalle de zona'}</h2>
      {current?.observation ? <>
        <p><strong>{current.name}</strong></p>
        <dl><div><dt>Personas observadas</dt><dd>{number(current.observation.personas)}</dd></div>
          <div><dt>Riesgo del motor{hour !== null ? ' · ' + String(hour).padStart(2, '0') + ':00' : ''}</dt><dd>{current.cell ? areaRisk(current.cell.indice) + ' · ' + number(current.cell.indice) : 'Sin medición'}</dd></div></dl>
        <h3>Maquinaria observada</h3>
        {Object.entries(current.observation.maquinaria || {}).length ? <ul>{Object.entries(current.observation.maquinaria).map(([k, v]) => <li key={k}>{areaHazardName(k)} · {number(v)}</li>)}</ul> : <p>Sin maquinaria informada.</p>}
        <h3>Peligros informados</h3><p>{current.observation.peligros?.length ? current.observation.peligros.map(areaHazardName).join(', ') : 'Sin peligros informados.'}</p>
        <p className="areavisibility">{current.observation.detalle_suficiente === true ? 'Detalle suficiente según visión' : current.observation.detalle_suficiente === false ? 'No se distingue el EPP' : 'Visibilidad del EPP sin informar'}</p>
      </> : <p>Esta zona aún no tiene una observación de área.</p>}
    </article></div>
    {inspect && <aside className="areainspection"><ClipboardList size={20} aria-hidden="true"/><div><strong>Inspección solicitada · {inspect.zona}</strong>
      <p>{inspect.motivo || inspect.mensaje_voz || 'Revisar la zona en terreno.'}</p></div><button type="button" onClick={onLive}>Ir a En vivo</button></aside>}
    <article className="areaimage"><h2><Camera size={19} aria-hidden="true"/> Cámara superior</h2>
      <p>La transmisión requiere una fuente censurada específica de la cámara superior. El esquema no representa un plano físico.</p>
      <CensoredCamera configured={__AREA_CENSORED_STREAM_CONFIGURED__} streamPath="/area-camera-stream" label="Transmisión censurada de cámara superior"/>
    </article>
  </section>;
}
