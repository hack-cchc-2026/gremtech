import React, { useEffect, useState } from 'react';
import { ArrowRight } from 'lucide-react';
import CensoredCamera from './CensoredCamera';
import { DibujoZona } from './PlanoObra';
import { Nivel } from './Guia';
import { StateBadge } from './PanelPrevencionista';
import { consentState } from './pendientes.js';
import { DibujoPeligro, Pictograma } from './Pictogramas';
import { SimboloRol, roleLabels } from './Roles';
import { alertasPorTipo, haceCuanto, nombreAlerta, nombrePeligro, observacionVigente, palabrasDeteccion,
  peligrosVistos, resumenEpp, ultimasAlertas, zonaActual } from './camaraVivo.js';
import './camara-en-vivo.css';

function useAhora(ms = 1000) {
  const [ahora, setAhora] = useState(Date.now());
  useEffect(() => { const t = setInterval(() => setAhora(Date.now()), ms); return () => clearInterval(t); }, [ms]);
  return ahora;
}

// Arriba a la izquierda: lo que la cámara detecta ahora, en palabras clave.
function Deteccion({ palabras }) {
  return <div className={'camvivo-deteccion' + (palabras.length ? '' : ' quieta')} role="status" aria-live="polite">
    <span className="camvivo-pulso" aria-hidden="true"/>
    {palabras.length ? palabras.map(p => <span key={p.texto} className={'camvivo-palabra tono-' + p.tono}>{p.texto}</span>)
      : <span className="camvivo-palabra">Analizando</span>}
  </div>;
}

// Abajo a la derecha: la zona, como el cartel que aparece al entrar a un lugar en un videojuego.
// Entra marcada y a los 3 segundos baja su opacidad; no desaparece.
function CartelZona({ zona }) {
  if (!zona) return null;
  return <div className="camvivo-zona" key={zona.id} aria-label={'Zona ' + zona.nombre}>
    <span className="camvivo-zona-eje">{zona.id.replace(/^Z-/, 'Zona ')}</span>
    <strong>{zona.nombre}</strong>
  </div>;
}

const tonoAlerta = a => ({ alta: 'alto', media: 'medio', baja: 'bajo' })[String(a.severidad || '').toLowerCase()] || 'medio';
function UltimasAlertas({ alerts, ahora, onAbrir }) {
  const lista = ultimasAlertas(alerts, 3);
  return <div className="camvivo-ultimas">
    {lista.length ? lista.map(a => <button type="button" key={a.id} className={'camvivo-alerta camvivo-n-' + tonoAlerta(a)} onClick={() => onAbrir(a.id)}>
      <i aria-hidden="true"/><strong>{nombreAlerta(a)}</strong><span>{a.zona || ''}</span><small>{haceCuanto(a.ts, ahora)}</small>
    </button>) : <p className="camvivo-sinalertas">Sin alertas por ahora. Las nuevas aparecerán aquí.</p>}
    {Array.from({ length: Math.max(0, 3 - Math.max(1, lista.length)) }, (_, i) => <span key={'v' + i} className="camvivo-alerta vacia" aria-hidden="true"/>)}
  </div>;
}

// Panel con pestañas de pictogramas: al pasar el mouse se despliega el nombre y el símbolo se anima.
const anchoEscritorio = () => typeof window !== 'undefined' && window.matchMedia?.('(min-width: 821px)').matches;

// Caja desplegable. En el celular parten cerradas (salvo las alertas) para no llenar la pantalla.
function Caja({ titulo, lado, resumen, abiertaInicial, children }) {
  const [abierta, setAbierta] = useState(abiertaInicial ?? anchoEscritorio());
  return <details className={'camvivo-caja lado-' + lado} open={abierta} onToggle={e => setAbierta(e.currentTarget.open)}>
    <summary><span className="camvivo-cajatitulo">{titulo}</span>{resumen && <span className="camvivo-cajaresumen">{resumen}</span>}
      <svg className="camvivo-flecha" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d="m6 9 6 6 6-6" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"/></svg></summary>
    <div className="camvivo-cajacuerpo">{children}</div>
  </details>;
}

function Panel({ titulo, pestanas }) {
  const [activa, setActiva] = useState(pestanas[0].id);
  const actual = pestanas.find(p => p.id === activa) || pestanas[0];
  return <div className="camvivo-panel">
    <div className="camvivo-panelcab"><div className="camvivo-pestanas" role="tablist" aria-label={titulo}>
      {pestanas.map(p => <button type="button" role="tab" key={p.id} aria-selected={p.id === actual.id} className="camvivo-pestana"
        onClick={() => setActiva(p.id)} title={p.titulo}><Pictograma nombre={p.id}/><span>{p.titulo}</span>
        {p.cuenta > 0 && <b>{p.cuenta > 99 ? '99+' : p.cuenta}</b>}</button>)}
    </div></div>
    <div className="camvivo-panelcuerpo" role="tabpanel" key={actual.id}>{actual.contenido}</div>
  </div>;
}

export default function CamaraEnVivo({ observation, receivedAt, alerts = [], zones = [], workers = [], cells = [], hour, go }) {
  const ahora = useAhora();
  const vigente = observacionVigente(observation, receivedAt, ahora);
  const palabras = palabrasDeteccion(observation, receivedAt, ahora);
  const zona = zonaActual(observation, zones);
  const enCamara = new Set(vigente ? observation.personas.map(p => p?.trabajador).filter(Boolean) : []);
  const peligros = vigente ? peligrosVistos(observation) : [];
  const tipos = alertasPorTipo(alerts);
  const epp = resumenEpp(vigente ? observation : null);
  const sinQr = vigente ? observation.personas.filter(p => !p?.trabajador).length : 0;
  const abrirAlerta = id => go('live', 'alertas', id);

  const informativo = [
    { id: 'zonas', titulo: 'Zonas', cuenta: zones.length, contenido: zones.length ? <ul className="camvivo-zonas">{zones.map(z => {
      const celda = cells.find(c => c.zona === z.id && c.hora === hour);
      return <li key={z.id} className={zona?.id === z.id ? 'actual' : ''}><DibujoZona nombre={z.nombre}/>
        <div><strong>{z.nombre}</strong><span>{z.id}{zona?.id === z.id ? ' · en cámara' : ''}</span></div><Nivel indice={celda?.indice}/></li>;
    })}</ul> : <p className="muted">Las zonas aparecerán cuando se cargue el plan de la obra.</p> },
    { id: 'trabajadores', titulo: 'Trabajadores', cuenta: workers.length, contenido: <>
      {workers.length ? <ul className="camvivo-personas">{workers.map(w => <li key={w.id} className={enCamara.has(w.id) ? 'actual' : ''}>
        <SimboloRol rol={w.rol}/><div><strong>{w.alias}</strong><span>{roleLabels[w.rol] || w.rol}{enCamara.has(w.id) ? ' · en cámara' : ''}</span></div>
        <StateBadge state={consentState(w)}/></li>)}</ul> : <p className="muted">Aún no hay personas registradas.</p>}
      <button type="button" className="camvivo-ir" onClick={() => go('workers', 'registrar')}>Registrar trabajador <ArrowRight size={15} aria-hidden="true"/></button></> },
    { id: 'qr', titulo: 'Códigos QR', contenido: <ul className="camvivo-qr">
      <li><span className="camvivo-qrcod">ZONA</span><div><strong>{zona ? zona.nombre : 'Sin zona leída'}</strong><span>El QR de la entrada fija dónde está la cámara.</span></div></li>
      <li><span className="camvivo-qrcod">TRAB</span><div><strong>{vigente ? enCamara.size + ' identificada' + (enCamara.size === 1 ? '' : 's') + (sinQr ? ', ' + sinQr + ' sin QR' : '') : 'Sin lectura reciente'}</strong>
        <span>El QR del casco dice quién es y su rol.</span></div></li>
      <li><span className="camvivo-qrcod">PELIGRO</span><div><strong>{peligros.filter(p => p.fuente === 'qr').map(p => nombrePeligro(p.codigo)).join(', ') || 'Ninguno leído'}</strong>
        <span>Marca cargas, zanjas o maquinaria en terreno.</span></div></li></ul> }
  ];
  const riesgos = [
    { id: 'peligros', titulo: 'Peligros', cuenta: peligros.length, contenido: peligros.length ? <ul className="camvivo-peligros">{peligros.map(p => <li key={p.clave}>
      <DibujoPeligro clave={p.clave}/><div><strong>{nombrePeligro(p.codigo)}</strong>
        <span>{p.fuente === 'qr' ? 'Marcado con QR' : 'Lo vio la cámara'}{p.cerca ? ' · ' + p.cerca + ' persona' + (p.cerca === 1 ? '' : 's') + ' cerca' : ''}</span></div></li>)}</ul>
      : <p className="muted">{vigente ? 'La cámara no ve peligros ahora.' : 'Sin lectura reciente de la cámara.'}</p> },
    { id: 'alertas', titulo: 'Alertas', cuenta: alerts.length, contenido: <>{tipos.length ? <ul className="camvivo-tipos">{tipos.slice(0, 5).map(t => <li key={t.codigo}>
      <strong>{t.nombre}</strong><i aria-hidden="true"><i style={{ width: Math.round(100 * t.veces / tipos[0].veces) + '%' }}/></i><b>{t.veces}</b></li>)}</ul>
      : <p className="muted">Sin alertas en la jornada.</p>}
      <button type="button" className="camvivo-ir" onClick={() => go('live', 'alertas')}>Revisar alertas <ArrowRight size={15} aria-hidden="true"/></button></> },
    { id: 'epp', titulo: 'Protección', contenido: epp.personas ? <ul className="camvivo-epp">{[['casco', 'Casco'], ['chaleco', 'Chaleco']].map(([k, n]) =>
      <li key={k}><strong>{n}</strong><span className="ok">{epp[k].con} lo llevan</span><span className={epp[k].sin ? 'falta' : ''}>{epp[k].sin} sin {n.toLowerCase()}</span></li>)}</ul>
      : <p className="muted">{vigente ? 'No hay personas a la vista.' : 'Sin lectura reciente de la cámara.'}</p> }
  ];

  return <div className="camvivo">
    <CensoredCamera>{<><Deteccion palabras={palabras}/><CartelZona zona={zona}/></>}</CensoredCamera>
    <p className="camvivo-detalles"><strong>Detalles</strong><span>Lo que pasa en la obra ahora. Toca cada caja para abrirla o cerrarla.</span></p>
    <Caja titulo="Últimas alertas" lado="alertas" abiertaInicial resumen={alerts.length ? alerts.length + ' en la jornada' : 'sin alertas'}>
      <UltimasAlertas alerts={alerts} ahora={ahora} onAbrir={abrirAlerta}/></Caja>
    <div className="camvivo-paneles">
      <Caja titulo="La obra" lado="info" resumen={zones.length + ' zonas · ' + workers.length + ' personas'}><Panel titulo="La obra" pestanas={informativo}/></Caja>
      <Caja titulo="Peligros y alertas" lado="peligro" resumen={peligros.length ? peligros.length + ' peligro' + (peligros.length === 1 ? '' : 's') + ' a la vista' : 'ninguno a la vista'}>
        <Panel titulo="Peligros y alertas" pestanas={riesgos}/></Caja>
    </div>
  </div>;
}
