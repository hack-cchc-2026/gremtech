import React, { Suspense, lazy, useEffect, useState } from 'react';
import areaExample from '../../docs/ejemplos/area.json';
import riskExample from '../../docs/ejemplos/simular_respuesta.json';
import CensoredCamera from './CensoredCamera';
import PlanoObra from './PlanoObra';
import { Estado } from './Guia';
import Slides from './Slides';
import { areaZones } from './areaData';
import './obra-desde-arriba.css';

// La escena 3D se carga aparte para no pesar en las demás secciones.
const Obra3D = lazy(() => import('./obra3d/Obra3D'));
const VideosObra = lazy(() => import('./videosObra/VideosObra'));

const fechaHora = ts => ts.slice(0, 10).split('-').reverse().join('-') + ' ' + ts.slice(11, 16) + ' h';
const number = n => Number.isFinite(n) ? n.toLocaleString('es-CL', { maximumFractionDigits: 2 }) : '—';
const horas = Array.from({ length: 10 }, (_, i) => i + 8);

// Portada: el plano de la obra para elegir una zona. Al elegirla se abre la escena 3D enfocada en ella.
// El detalle de riesgo de la zona vive en Mapa de riesgo (`onRiesgo`).
export default function ObraDesdeArriba({ area, receivedAt, cells, zones, connected, aviso, onLive, onRiesgo, go, destino, obra, allowFallbackExample = true, alerts = [], trabajadores, horaRiesgo = 11, onHoraRiesgo, mensajesAgente = [] }) {
  const [mode, setMode] = useState('auto');
  const [selected, setSelected] = useState('');
  const [now, setNow] = useState(Date.now);
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 5000); return () => clearInterval(timer); }, []);
  const example = mode === 'example' || (mode === 'auto' && !area && allowFallbackExample);
  const observation = example ? areaExample : area;
  // El riesgo real del motor se usa aunque aún no haya observación desde arriba; el ejemplo solo si se pide o no hay nada.
  const riesgoEjemplo = mode === 'example' || (example && !cells?.length);
  const celdas = riesgoEjemplo ? riskExample.celdas : cells;
  const rows = areaZones(observation, zones, example ? riskExample.celdas : cells);
  const zonasPlano = zones?.length ? zones : rows.map(z => ({ id: z.id, nombre: z.name }));
  const fresh = !example && connected && receivedAt && now - receivedAt < 15000;
  const dichoPorElAgente = (mensajesAgente || []).filter(m => m.de === 'area' && m.texto).slice(-3).reverse();
  const estado = ts => <p className="areastatus" role="status">{example ? 'Datos de ejemplo, no la obra en vivo' : !area ? 'Aún no recibimos observaciones desde arriba' : fresh && ts === area.ts ? 'Datos en vivo' : 'Última observación, puede no estar al día'}
    {ts && <> · {fechaHora(ts)}</>}</p>;
  const notaZona = id => {
    const z = rows.find(r => r.id === id)?.observation;
    const nAlertas = (example ? [] : alerts).filter(a => a.zona === id).length;
    const partes = [z && Number.isFinite(z.personas) ? number(z.personas) + (z.personas === 1 ? ' persona' : ' personas') : null,
      nAlertas ? nAlertas + (nAlertas === 1 ? ' alerta' : ' alertas') : null,
      z?.detalle_suficiente === false && z.personas > 0 ? 'EPP sin distinguir' : null].filter(Boolean);
    return partes.length ? partes.join(' · ') : null;
  };
  const filtros = <div className="obra3dfiltros">{onHoraRiesgo && <label className="areamode campohora">Hora<select value={horaRiesgo} onChange={e => onHoraRiesgo(Number(e.target.value))}>
      {horas.map(h => <option key={h} value={h}>{h}:00</option>)}</select></label>}
    <label className="areamode campohora">Datos<select value={mode} onChange={e => { setMode(e.target.value); setSelected(''); }}>
      <option value="auto">Los más recientes</option><option value="example">De ejemplo</option></select></label></div>;
  return <div className="areaview"><Slides id="area" go={go} destino={destino} aviso={aviso}
    slides={[
    { id: 'plano', titulo: 'Elige una zona', ayuda: 'Cada recinto es una zona del plan de trabajo. Es un esquema: no indica tamaño ni ubicación real. El color es el riesgo estimado para la hora elegida; abajo, lo que vio la cámara superior.',
      extra: filtros,
      contenido: ir => zonasPlano.length ? <>
        <PlanoObra zonas={zonasPlano} celdas={celdas || []} hora={horaRiesgo} elegida={selected} obra={obra} nota={notaZona}
          onElegir={id => { setSelected(id); ir('escena'); }}/>
        {estado(observation?.ts)}</>
        : <Estado titulo="Todavía no hay zonas">Aparecerán cuando se cargue el plan de la obra.</Estado> },
    { id: 'escena', titulo: 'Obra en 3D', ayuda: 'Escena 3D simulada para orientarse: el edificio, las máquinas y las personas son una representación, y la posición de cada zona es ilustrativa. El color de cada zona y sus alertas sí son los datos que llegan del motor Monte Carlo y del backend' + (example ? ' (ahora, datos de ejemplo).' : '.') + ' Con las flechas a los lados cambias de cámara.',
      extra: filtros,
      contenido: ir => <Suspense fallback={<Estado tono="cargando" titulo="Cargando la escena 3D"/>}>
        <Obra3D zonas={rows} celdas={celdas} hora={horaRiesgo} alertas={alerts} ejemplo={riesgoEjemplo} observacionEjemplo={example} trabajadores={trabajadores}
          elegida={selected} onElegir={setSelected} onDetalle={onRiesgo} onLive={onLive} onVideos={() => ir('videos')}/></Suspense> },
    { id: 'camara', titulo: 'Cámara superior', ayuda: 'Transmisión censurada de la cámara que mira la obra desde arriba.' + (observation?.camara ? ' Cámara ' + observation.camara + '.' : ''), contenido: <>
      <CensoredCamera configured={__AREA_CENSORED_STREAM_CONFIGURED__} streamPath="/area-camera-stream" label="Transmisión censurada de cámara superior"/>
      {estado(observation?.ts)}
      {rows.some(z => z.observation) && <ul className="areaaviso" aria-label="Lo que ve la cámara superior por zona">{rows.filter(z => z.observation).map(z => <li key={z.id}>
        <strong>{z.name}</strong>: {number(z.observation.personas)} {z.observation.personas === 1 ? 'persona' : 'personas'}
        {z.observation.detalle_suficiente === false && z.observation.personas > 0 && ' · desde arriba no se distingue el EPP'}</li>)}</ul>}
      {dichoPorElAgente.length > 0 && <div className="areaagente" aria-label="Lo que dice el agente de área">
        <strong>Halcón, el agente de área</strong>
        <ul>{dichoPorElAgente.map(m => <li key={m.id || m.ts}><span>{m.ts ? m.ts.slice(11, 16) : ''}</span> {m.texto}</li>)}</ul></div>}
    </> },
    { id: 'videos', titulo: 'Videos de obra', ayuda: 'Otra forma de ver la obra: videos reales de construcción reproducidos como si fueran las cámaras en vivo. Los recuadros, la censura de caras y las alertas son los que mostraría la app; la detección se calculó sobre cada clip con el mismo tipo de modelo que usa la visión. Son videos de referencia, no de esta obra, y sus alertas no se guardan.',
      contenido: <Suspense fallback={<Estado tono="cargando" titulo="Cargando los videos de obra"/>}><VideosObra onLive={onLive}/></Suspense> }
  ]}/></div>;
}
