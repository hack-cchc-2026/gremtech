import React, { Suspense, lazy, useEffect, useState } from 'react';
import { ClipboardList } from 'lucide-react';
import areaExample from '../../docs/ejemplos/area.json';
import riskExample from '../../docs/ejemplos/simular_respuesta.json';
import CensoredCamera from './CensoredCamera';
import { Estado, Nivel } from './Guia';
import Slides from './Slides';
import { areaHour, areaZones, areaRisk, areaHazardName } from './areaData';
import './obra-desde-arriba.css';

// La escena 3D se carga aparte para no pesar en las demás secciones.
const Obra3D = lazy(() => import('./obra3d/Obra3D'));
const VideosObra = lazy(() => import('./videosObra/VideosObra'));

const fechaHora = ts => ts.slice(0, 10).split('-').reverse().join('-') + ' ' + ts.slice(11, 16) + ' h';
const number = n => Number.isFinite(n) ? n.toLocaleString('es-CL', { maximumFractionDigits: 2 }) : '—';

export default function ObraDesdeArriba({ area, receivedAt, cells, zones, connected, instruction, onLive, go, destino, allowFallbackExample = true, alerts = [], trabajadores, horaRiesgo = 11, onHoraRiesgo, mensajesAgente = [] }) {
  const [mode, setMode] = useState('auto');
  const [selected, setSelected] = useState('');
  const [now, setNow] = useState(Date.now);
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 5000); return () => clearInterval(timer); }, []);
  const example = mode === 'example' || (mode === 'auto' && !area && allowFallbackExample);
  const observation = example ? areaExample : area;
  // En 3D el riesgo real del motor se usa aunque aún no haya observación desde arriba; el ejemplo solo si se pide o no hay nada.
  const riesgoEjemplo = mode === 'example' || (example && !cells?.length);
  const rows = areaZones(observation, zones, example ? riskExample.celdas : cells);
  const current = rows.find(z => z.id === selected) || rows.find(z => z.observation?.detalle_suficiente === false) || rows.find(z => z.observation) || rows[0];
  const fresh = !example && connected && receivedAt && now - receivedAt < 15000;
  const inspect = instruction?.accion === 'inspeccionar' ? instruction : null;
  const hour = areaHour(current?.ts);
  const dichoPorElAgente = (mensajesAgente || []).filter(m => m.de === 'area' && m.texto).slice(-3).reverse();
  // Solo es «en vivo» la zona que vino en el último mensaje: las demás conservan la hora en que se vieron.
  const estado = ts => <p className="areastatus" role="status">{example ? 'Datos de ejemplo, no la obra en vivo' : !area ? 'Aún no recibimos observaciones desde arriba' : fresh && ts === area.ts ? 'Datos en vivo' : 'Última observación, puede no estar al día'}
    {ts && <> · {fechaHora(ts)}</>}</p>;
  return <div className="areaview"><Slides id="area" go={go} destino={destino}
    aviso={inspect && <aside className="areainspection"><ClipboardList size={20} aria-hidden="true"/><div><strong>Te piden inspeccionar la zona {inspect.zona}</strong>
      <p>{inspect.motivo || inspect.mensaje_voz || 'Revisar la zona en terreno.'}</p></div><button type="button" onClick={onLive}>Ir a En vivo</button></aside>}
    slides={[
    { id: 'camara', titulo: 'Cámara superior', ayuda: 'Transmisión censurada de la cámara que mira la obra desde arriba.' + (observation?.camara ? ' Cámara ' + observation.camara + '.' : ''), contenido: <>
      <CensoredCamera configured={__AREA_CENSORED_STREAM_CONFIGURED__} streamPath="/area-camera-stream" label="Transmisión censurada de cámara superior"/>
      {estado(observation?.ts)}
      {rows.some(z => z.observation) && <ul className="areaaviso" aria-label="Lo que ve la cámara superior por zona">{rows.filter(z => z.observation).map(z => <li key={z.id}>
        <strong>{z.name}</strong>: {number(z.observation.personas)} {z.observation.personas === 1 ? 'persona' : 'personas'}
        {z.observation.detalle_suficiente === false && ' · desde arriba no se distingue el EPP'}</li>)}</ul>}
      {dichoPorElAgente.length > 0 && <div className="areaagente" aria-label="Lo que dice el agente de área">
        <strong>El agente de área</strong>
        <ul>{dichoPorElAgente.map(m => <li key={m.id || m.ts}><span>{m.ts ? m.ts.slice(11, 16) : ''}</span> {m.texto}</li>)}</ul></div>}
    </> },
    { id: 'videos', titulo: 'Videos de obra', ayuda: 'Otra forma de ver la obra: videos reales de construcción reproducidos como si fueran las cámaras en vivo. Los recuadros, la censura de caras y las alertas son los que mostraría la app; la detección se calculó sobre cada clip con el mismo tipo de modelo que usa la visión. Son videos de referencia, no de esta obra, y sus alertas no se guardan.',
      contenido: <Suspense fallback={<Estado tono="cargando" titulo="Cargando los videos de obra"/>}><VideosObra onLive={onLive}/></Suspense> },
    { id: 'zonas', titulo: 'Elige una zona', ayuda: 'Cada tarjeta es una zona. Su posición en pantalla no corresponde a un plano. El color muestra el riesgo estimado ' + (example ? 'del ejemplo.' : 'para la hora observada.'),
      extra: <label className="areamode campohora">Datos<select value={mode} onChange={e => { setMode(e.target.value); setSelected(''); }}>
        <option value="auto">Los más recientes</option><option value="example">De ejemplo</option></select></label>,
      contenido: ir => <>{estado(observation?.ts)}<div className="areagrid">{rows.map(z => {
        const level = areaRisk(z.cell?.indice);
        return <button key={z.id} type="button" className={'areazone ' + (z.cell ? level.toLowerCase() : 'unknown')} onClick={() => { setSelected(z.id); ir('detalle'); }}>
          <strong>{z.name}</strong><span>{z.observation && Number.isFinite(z.observation.personas) ? z.observation.personas + (z.observation.personas === 1 ? ' persona' : ' personas') : 'Sin observación'}
            {z.observation && z.ts !== observation?.ts && <small className="areahora">Vista el {fechaHora(z.ts)}</small>}</span>
          <Nivel indice={z.cell?.indice}/></button>;
      })}</div>
      {!rows.length && <Estado titulo="Todavía no hay zonas">Aparecerán cuando se cargue el plan de la obra.</Estado>}</> },
    { id: 'detalle', titulo: 'Qué se ve en la zona', extra: current && <span className="slidecontexto">{current.name}</span>, contenido: <div className="areadetail">{current?.observation ? <>{estado(current.ts)}
        <dl><div><dt>Personas</dt><dd>{number(current.observation.personas)}</dd></div>
          <div><dt>Riesgo{hour !== null ? ' · ' + String(hour).padStart(2, '0') + ':00' : ''}</dt><dd>{current.cell ? areaRisk(current.cell.indice) : 'Sin medición'}</dd></div>
          <div><dt>Maquinaria</dt><dd>{Object.entries(current.observation.maquinaria || {}).map(([k, v]) => areaHazardName(k) + ' (' + number(v) + ')').join(', ') || 'No informada'}</dd></div>
          <div><dt>Peligros</dt><dd>{current.observation.peligros?.length ? current.observation.peligros.map(areaHazardName).join(', ') : 'No informados'}</dd></div></dl>
        <p className="areavisibility">{current.observation.detalle_suficiente === true ? 'La imagen permite distinguir los elementos de protección.' : current.observation.detalle_suficiente === false ? 'Desde arriba no se distinguen los elementos de protección. Conviene inspeccionar en terreno.' : 'No se informó si se distinguen los elementos de protección.'}</p>
      </> : <Estado titulo="Sin observación de esta zona">La cámara superior todavía no informa personas ni maquinaria aquí.</Estado>}</div> },
    { id: 'escena', titulo: 'Obra en 3D', ayuda: 'Escena 3D simulada para orientarse: el edificio, las máquinas y las personas son una representación, y la posición de cada zona es ilustrativa. El color de cada zona y sus alertas sí son los datos que llegan del motor Monte Carlo y del backend' + (example ? ' (ahora, datos de ejemplo).' : '.'),
      extra: <div className="obra3dfiltros">{onHoraRiesgo && <label className="areamode campohora">Hora<select value={horaRiesgo} onChange={e => onHoraRiesgo(Number(e.target.value))}>
          {Array.from({ length: 10 }, (_, i) => <option key={i} value={i + 8}>{i + 8}:00</option>)}</select></label>}
        <label className="areamode campohora">Datos<select value={mode} onChange={e => { setMode(e.target.value); setSelected(''); }}>
          <option value="auto">Los más recientes</option><option value="example">De ejemplo</option></select></label></div>,
      contenido: ir => <Suspense fallback={<Estado tono="cargando" titulo="Cargando la escena 3D"/>}>
        <Obra3D zonas={rows} celdas={riesgoEjemplo ? riskExample.celdas : cells} hora={horaRiesgo} alertas={alerts} ejemplo={riesgoEjemplo} observacionEjemplo={example} trabajadores={trabajadores}
          elegida={selected} onElegir={setSelected} onDetalle={id => { setSelected(id); ir('detalle'); }} onLive={onLive} onVideos={() => ir('videos')}/></Suspense> }
  ]}/></div>;
}
