import React, { useEffect, useId, useRef, useState } from 'react';
import { ArrowRight, BellRing, Camera, CircleAlert, ClipboardCheck, FileCheck2, Gauge, Map, Route, Scale, TriangleAlert, Users } from 'lucide-react';
import { StateBadge } from './PanelPrevencionista';
import { alertLevel, cuenta } from './pendientes.js';

// Botón con panel desplegable. Con `alPasar`, el ratón encima muestra una vista previa y el clic la deja fija.
function Desplegable({ clase, etiqueta, titulo, boton, alPasar = false, children }) {
  const [abierto, setAbierto] = useState(false);
  const ref = useRef(null);
  const fijo = useRef(false);
  const reloj = useRef(null);
  const id = useId();
  const cerrar = () => { clearTimeout(reloj.current); fijo.current = false; setAbierto(false); };
  useEffect(() => {
    if (!abierto) return;
    const fuera = e => { if (!ref.current?.contains(e.target)) cerrar(); };
    const escape = e => { if (e.key === 'Escape') { if (ref.current?.contains(document.activeElement)) ref.current.querySelector('button').focus(); cerrar(); } };
    document.addEventListener('pointerdown', fuera);
    document.addEventListener('keydown', escape);
    return () => { document.removeEventListener('pointerdown', fuera); document.removeEventListener('keydown', escape); };
  }, [abierto]);
  useEffect(() => () => clearTimeout(reloj.current), []);
  return <div ref={ref} className={'desplegable ' + clase}
    onPointerEnter={e => { if (alPasar && e.pointerType === 'mouse') { clearTimeout(reloj.current); setAbierto(true); } }}
    onPointerLeave={e => { if (alPasar && e.pointerType === 'mouse' && !fijo.current) reloj.current = setTimeout(cerrar, 180); }}
    onBlur={e => { if (e.relatedTarget && !ref.current.contains(e.relatedTarget)) cerrar(); }}>
    <button type="button" className="desplegableboton" aria-label={etiqueta} aria-expanded={abierto} aria-controls={id}
      onClick={() => { if (abierto && (fijo.current || !alPasar)) cerrar(); else { fijo.current = true; setAbierto(true); } }}>{boton}</button>
    <div id={id} className="desplegablepanel" role="region" aria-label={titulo} hidden={!abierto}>
      <strong className="desplegabletitulo">{titulo}</strong>{abierto && children(cerrar)}</div>
  </div>;
}

const niveles = { alto: 'Alto', medio: 'Medio', bajo: 'Bajo' };

export function MenuAlertas({ pendientes, reviews, connected, onAbrir }) {
  const sinLeer = pendientes.filter(p => p.sinLeer).length;
  return <Desplegable clase="menualertas" titulo="Alertas pendientes"
    etiqueta={'Alertas: ' + cuenta(pendientes.length, 'pendiente', 'pendientes') + (sinLeer ? ', ' + sinLeer + ' sin leer' : '')}
    boton={<><span className="conpunto"><CircleAlert size={24} aria-hidden="true"/>{sinLeer > 0 && <i className="puntosinleer"/>}</span><b>{pendientes.length}</b></>}>
    {cerrar => <>
      {!pendientes.length && <p className="desplegablevacio">{connected ? 'No quedan alertas por evaluar.' : 'Aparecerán cuando se recupere la conexión.'}</p>}
      <ul>{pendientes.map(({ alerta, sinLeer }) => { const nivel = alertLevel(alerta, reviews); return <li key={alerta.id}>
        <button type="button" className={sinLeer ? 'sinleer' : ''} onClick={() => { cerrar(); onAbrir(alerta.id); }}>
          <i className="puntosinleer" hidden={!sinLeer}/><span>{sinLeer && <span className="sr-only">Sin leer. </span>}<strong>{alerta.mensaje}</strong>
            <small>Zona {alerta.zona}{alerta.ts ? ' · ' + alerta.ts.slice(11, 16) + ' h' : ''}</small></span>
          {niveles[nivel] && <span className={'nivel nivel-' + nivel}>{niveles[nivel]}</span>}</button></li>; })}</ul>
      <button type="button" className="desplegablepie" onClick={() => { cerrar(); onAbrir(); }}>Ver todas las alertas <ArrowRight size={17} aria-hidden="true"/></button></>}
  </Desplegable>;
}

const iconoTarea = { alertas: TriangleAlert, factores: Gauge, consentimientos: FileCheck2, trabajadores: Users, recorrido: Route };

export function MenuPendientes({ tareas, onTarea }) {
  const total = tareas.filter(t => t.pendiente).length;
  return <Desplegable clase="menupendientes" titulo="Por hacer hoy" alPasar etiqueta={'Por hacer hoy: ' + cuenta(total, 'pendiente', 'pendientes')}
    boton={<><ClipboardCheck size={24} aria-hidden="true"/><b>{total}</b></>}>
    {cerrar => <ul>{tareas.map((t, n) => { const Icon = iconoTarea[t.id]; return <li key={t.id}>
      <button type="button" className={n === 0 && t.pendiente ? 'masurgente' : ''} onClick={() => { cerrar(); onTarea(t); }}>
        <Icon size={20} aria-hidden="true"/><span>{n === 0 && t.pendiente && <em>Lo más urgente</em>}<strong>{t.label}</strong><small>{t.detail}</small></span>
        <StateBadge state={t.state}/></button></li>; })}</ul>}
  </Desplegable>;
}

const principales = [
  { id: 'risk', icon: Map, label: 'Riesgos' },
  { id: 'live', ancla: 'alertas', icon: BellRing, label: 'Alertas' },
  { id: 'live', ancla: 'camara', icon: Camera, label: 'Cámara' },
  { id: 'scenarios', icon: Scale, label: 'Escenarios' }
];

// Barra de tareas fija: las cuatro opciones principales, siempre a la vista.
export function BarraInferior({ page, pantalla, go }) {
  return <nav className="barrainferior" aria-label="Opciones principales">{principales.map(({ id, ancla, icon: Icon, label }) =>
    <button type="button" key={label} aria-current={page === id && (!ancla || pantalla === ancla) ? 'page' : undefined} onClick={() => go(id, ancla)}>
      <Icon size={25} aria-hidden="true"/><span>{label}</span></button>)}</nav>;
}
