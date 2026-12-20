import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { CheckCheck, ChevronUp, Eye, Lightbulb, MessagesSquare, Search, ThumbsDown, ThumbsUp, TriangleAlert, UserRound } from 'lucide-react';
import example from '../../docs/ejemplos/ws_agente.json';
import { agentActions } from './agentData.js';
import { InfoHelp } from './UiHelp';
import { secciones } from './secciones';
import './panel-agentes.css';

// Quiénes conversan. Cada agente tiene nombre, cara y forma de hablar propias; los textos de los mensajes son los
// que llegan del backend, sin cambios.
export const perfiles = {
  area: { nombre: 'Halcón', rol: 'Agente de área', lado: 'izquierda',
    lema: 'Vista de pájaro. Cuento personas y máquinas en cada zona y aviso cuando desde arriba no alcanzo a ver el EPP.',
    escuchando: 'mirando la obra desde arriba' },
  terreno: { nombre: 'Baqueano', rol: 'Agente de terreno', lado: 'derecha',
    lema: 'Conozco cada rincón de la obra. Voy a la zona, miro de cerca y cuento lo que encontré.',
    escuchando: 'atento a lo que pida Halcón' },
  persona: { nombre: 'Equipo en terreno', rol: 'Persona', lado: 'derecha' }
};

const iconoAccion = { observa: Eye, pide_inspeccion: Search, acusa: CheckCheck, hallazgo: TriangleAlert, recomienda: Lightbulb, aprobada: ThumbsUp, rechazada: ThumbsDown };

export function CaraAgente({ de, size = 40 }) {
  if (de === 'area') return <svg className="caraagente cara-area" width={size} height={size} viewBox="0 0 48 48" aria-hidden="true">
    <circle cx="24" cy="24" r="24" fill="#062d41"/><circle cx="24" cy="24" r="21" fill="none" stroke="#07a0c3" strokeWidth="1.5" strokeDasharray="3 4"/>
    <path d="M6 22c6-3 11-3 15 1M42 22c-6-3-11-3-15 1" fill="none" stroke="#5fd0ea" strokeWidth="2.4" strokeLinecap="round"/>
    <path d="M14 27c3-5 6-7 10-7s7 2 10 7c-3 5-6 7-10 7s-7-2-10-7Z" fill="#e1f2f6"/>
    <circle className="carapupila" cx="24" cy="27" r="4.200" fill="#07a0c3"/><circle cx="25.300" cy="25.700" r="1.300" fill="#fff"/></svg>;
  if (de === 'terreno') return <svg className="caraagente cara-terreno" width={size} height={size} viewBox="0 0 48 48" aria-hidden="true">
    <circle cx="24" cy="24" r="24" fill="#f0b90b"/>
    <path d="M24 36c-6 0-10-4-10-9v-2h20v2c0 5-4 9-10 9Z" fill="#fff1d0"/>
    <path d="M12 22a12 12 0 0 1 24 0Z" fill="#e07b00"/><rect x="9" y="21" width="30" height="4" rx="2" fill="#c26400"/><rect x="22" y="10" width="4" height="8" rx="2" fill="#ffd35c"/>
    <circle className="caraojo" cx="20" cy="29" r="1.600" fill="#062d41"/><circle className="caraojo" cx="28" cy="29" r="1.600" fill="#062d41"/>
    <path d="M20.500 32.500c2 1.400 5 1.400 7 0" fill="none" stroke="#062d41" strokeWidth="1.500" strokeLinecap="round"/></svg>;
  return <span className="caraagente cara-persona" style={{ width: size, height: size }} aria-hidden="true"><UserRound size={size * .55}/></span>;
}

const hora = ts => { const d = new Date(ts); return ts && !Number.isNaN(d.getTime()) ? d.toLocaleTimeString('es-CL', { hour: '2-digit', minute: '2-digit' }) : ''; };
const dia = ts => { const d = new Date(ts); return ts && !Number.isNaN(d.getTime()) ? d.toLocaleDateString('es-CL', { weekday: 'long', day: 'numeric', month: 'long' }) : 'Sin fecha'; };

// Conversación de ejemplo: el mensaje del contrato y tres respuestas hechas para mostrar cómo se ve el chat.
const conversacionEjemplo = [
  { ...example, id: 'EJ-1', ts: '2026-12-19T11:48:02-03:00', de: 'area', para: 'terreno', accion: 'observa', texto: 'Cambio de turno en Z-C: entra el montacargas y suben a 4 las personas en el patio.' },
  { ...example, id: 'EJ-2' },
  { ...example, id: 'EJ-3', ts: '2026-12-19T11:51:15-03:00', de: 'terreno', para: 'area', accion: 'acusa', texto: 'Recibido. Voy a Z-C a revisar el EPP de quienes trabajan cerca del montacargas.' },
  { ...example, id: 'EJ-4', ts: '2026-12-19T11:58:40-03:00', de: 'terreno', para: 'area', accion: 'hallazgo', texto: 'En Z-C, 3 de 4 con casco y chaleco. A uno le faltaba el chaleco: ya se lo puso. Sigo atento.' }
].map(m => ({ ...m, es_ejemplo: true }));

function Burbuja({ m, primera }) {
  const [abierta, setAbierta] = useState(false);
  const p = perfiles[m.de] || { nombre: m.de || 'Origen sin informar', lado: 'izquierda' };
  const Icono = iconoAccion[m.accion] || MessagesSquare;
  const refs = [['Instrucción', m.refs?.instruccion_id], ['Alerta', m.refs?.alerta_id], ['Recomendación', m.refs?.recomendacion_id]].filter(([, v]) => v);
  const para = perfiles[m.para]?.nombre || m.para;
  return <li className={'chatfila ' + p.lado + ' de-' + (m.de || 'otro') + (primera ? ' primera' : '')}>
    <span className="chatcara">{primera && <CaraAgente de={m.de} size={38}/>}</span>
    <div className="chatburbuja">
      {primera && <strong className="chatautor">{p.nombre}{para && <small> a {para}</small>}</strong>}
      <span className={'chataccion accion-' + (m.accion || 'otra')}><Icono size={13} aria-hidden="true"/>{agentActions[m.accion] || m.accion || 'Mensaje'}{m.zona && ' · ' + m.zona}</span>
      <p>{m.texto}</p>
      <span className="chatpie">{m.es_ejemplo === true && <em>ejemplo</em>}
        {(refs.length > 0 || m.modelo) && <button type="button" className="chatrefsboton" aria-expanded={abierta} onClick={() => setAbierta(a => !a)}>{abierta ? 'Ocultar' : 'Referencias'}</button>}
        <time dateTime={m.ts || undefined}>{hora(m.ts)}</time></span>
      {abierta && <span className="chatrefs">{refs.map(([k, v]) => <span key={k}>{k} · {v}</span>)}{m.modelo && <span>Modelo · {m.modelo}</span>}</span>}
    </div>
  </li>;
}

const PRIMEROS = 12;

// Chat entre agentes, como una mensajería interna: lo más nuevo abajo y el historial se carga hacia arriba.
export default function PanelAgentes({ messages = [], historial, connected }) {
  const [cuantos, setCuantos] = useState(PRIMEROS);
  const [source, setSource] = useState('live');
  const [zone, setZone] = useState('all');
  const caja = useRef(null);
  const pegadoAbajo = useRef(true);
  const alturaAntes = useRef(null);
  const sourceMessages = source === 'example' ? conversacionEjemplo : [...messages].sort((a, b) => (Date.parse(b.ts) || 0) - (Date.parse(a.ts) || 0));
  const zones = [...new Set(sourceMessages.map(m => m.zona).filter(Boolean))].sort();
  const filtrados = zone === 'all' ? sourceMessages : sourceMessages.filter(m => m.zona === zone);
  const visibles = filtrados.slice(0, cuantos).reverse();
  const ultimo = visibles[visibles.length - 1];
  // Halcón pidió una inspección y Baqueano todavía no responde: se muestra que va en camino.
  const enCamino = source === 'live' && connected && ultimo?.de === 'area' && ultimo?.accion === 'pide_inspeccion';
  const { label, icon: Icon, intro } = secciones.agents;

  useLayoutEffect(() => {
    const el = caja.current; if (!el) return;
    if (alturaAntes.current !== null) { el.scrollTop = el.scrollHeight - alturaAntes.current; alturaAntes.current = null; }
    else if (pegadoAbajo.current) el.scrollTop = el.scrollHeight;
  }, [visibles.length, ultimo?.id, source, zone, enCamino]);
  useEffect(() => { pegadoAbajo.current = true; }, [source, zone]);
  function anteriores() { alturaAntes.current = caja.current?.scrollHeight ?? null; setCuantos(n => n + 20); }
  const cambiar = (fn) => { fn(); setCuantos(PRIMEROS); };

  return <div className="agentpanel agentchat">
    <div className="slideseccion"><Icon size={22} aria-hidden="true"/><h1>{label}</h1><InfoHelp label={'Para qué sirve ' + label}>{intro}</InfoHelp></div>
    <div className="chatgrid">
      <section className="chatventana" aria-label="Chat entre agentes">
        <header className="chatcabeza">
          <span className="chatcaras"><CaraAgente de="area" size={36}/><CaraAgente de="terreno" size={36}/></span>
          <div><strong>Halcón y Baqueano</strong><small className={connected ? 'enlinea' : ''}><i aria-hidden="true"/>{source === 'example' ? 'Conversación de ejemplo' : connected ? 'En línea · conversan sobre la obra' : 'Sin conexión · último chat recibido'}</small></div>
          <div className="chatfiltros">
            <label>Mostrar<select value={source} onChange={e => cambiar(() => { setSource(e.target.value); setZone('all'); })}>
              <option value="live">De la obra</option><option value="example">Ejemplo</option></select></label>
            {zones.length > 1 && <label>Zona<select value={zone} onChange={e => cambiar(() => setZone(e.target.value))}>
              <option value="all">Todas</option>{zones.map(z => <option key={z} value={z}>{z}</option>)}</select></label>}
          </div>
        </header>
        <div className="chatmensajes" ref={caja} tabIndex={0} aria-label="Mensajes, del más antiguo al más nuevo"
          onScroll={e => { const el = e.currentTarget; pegadoAbajo.current = el.scrollHeight - el.scrollTop - el.clientHeight < 40; }}>
          {filtrados.length > cuantos && <button type="button" className="chatanteriores" onClick={anteriores}><ChevronUp size={16} aria-hidden="true"/>Ver conversación anterior ({filtrados.length - cuantos})</button>}
          {source === 'live' && !historial && visibles.length > 0 && <p className="chataviso">Se muestran los mensajes recibidos desde que entraste.</p>}
          {!visibles.length ? <div className="chatvacio">
            <span className="chatcaras grande"><CaraAgente de="area" size={64}/><CaraAgente de="terreno" size={64}/></span>
            <strong>{zone !== 'all' ? 'No hay mensajes de esta zona' : connected ? 'Todavía no conversan' : 'Aún no podemos mostrar el chat'}</strong>
            <p>{zone !== 'all' ? 'Prueba con otra zona.' : connected ? 'Cuando Halcón vea algo que revisar, se lo pedirá a Baqueano y lo leerás aquí.' : 'Aparecerá cuando se recupere la conexión con la obra.'}</p>
            {source === 'live' && <button type="button" className="agentlink" onClick={() => cambiar(() => { setSource('example'); setZone('all'); })}>Ver una conversación de ejemplo</button>}
          </div> : <ol className="chatlista">{visibles.map((m, i) => {
            const antes = visibles[i - 1];
            const nuevoDia = !antes || dia(antes.ts) !== dia(m.ts);
            return <React.Fragment key={m.id}>
              {nuevoDia && <li className="chatdia" aria-hidden="true"><span>{dia(m.ts)}</span></li>}
              <Burbuja m={m} primera={nuevoDia || antes.de !== m.de}/>
            </React.Fragment>;
          })}
            {enCamino && <li className="chatfila derecha de-terreno primera chatescribiendo" role="status">
              <span className="chatcara"><CaraAgente de="terreno" size={38}/></span>
              <div className="chatburbuja"><span className="chatpuntos" aria-hidden="true"><i/><i/><i/></span><small>Baqueano va a revisar {ultimo.zona || 'la zona'}…</small></div></li>}
          </ol>}
        </div>
        <footer className="chatpiechat">Solo lectura: los agentes conversan entre ellos. Tú decides en Escenarios y respondes las inspecciones desde el aviso.</footer>
      </section>
      <div className="chatperfiles" role="complementary" aria-label="Quiénes conversan">
        {['area', 'terreno'].map(id => { const p = perfiles[id]; return <article key={id} className={'chatperfil perfil-' + id}>
          <CaraAgente de={id} size={56}/><div><h2>{p.nombre}</h2><small>{p.rol}</small></div>
          <p>«{p.lema}»</p>
          <span className={'chatestado' + (connected ? ' enlinea' : '')}><i aria-hidden="true"/>{connected ? p.escuchando : 'desconectado'}</span>
        </article>; })}
      </div>
    </div>
  </div>;
}
