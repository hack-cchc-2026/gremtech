import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { AlertTriangle, BarChart3, Camera, Check, ChevronRight, Layers, Radio, Shield, Smartphone, Users, Volume2 } from 'lucide-react';
import simulation from '../../docs/ejemplos/simular_respuesta.json';
import optimization from '../../docs/ejemplos/optimizar_respuesta.json';
import recommendation from '../../docs/ejemplos/recomendacion.json';
import alertExample from '../../docs/ejemplos/ws_alerta.json';
import instructionExample from '../../docs/ejemplos/ws_instruccion.json';
import './style.css';
import './portada.css';
import './panel.css';
import './acceso.css';
import PanelPrevencionista from './PanelPrevencionista';

const pages = [
  ['live', 'En vivo', Radio], ['risk', 'Mapa de riesgo', Layers],
  ['scenarios', 'Escenarios', BarChart3], ['workers', 'Trabajadores', Users],
  ['mobile', 'Vista del portador', Smartphone]
];
const zones = ['Z-A', 'Z-B', 'Z-C', 'Z-D'];
const roles = ['constructor', 'soldador', 'operador_maquinaria', 'ingeniero', 'prevencionista', 'supervisor'];
const companies = [
  { id: 'empresa-a', name: 'Empresa A de ejemplo', work: 'Obra de ejemplo', hasData: true },
  { id: 'empresa-b', name: 'Empresa B de ejemplo', work: 'Obra B de ejemplo', hasData: false }
];
const fmt = n => Number(n || 0).toLocaleString('es-CL', { maximumFractionDigits: 2 });
const pct = n => fmt(n * 100) + '%';
const level = n => n >= 3 ? 'high' : n >= 1.5 ? 'medium' : 'low';
const labels = { high: 'Alto', medium: 'Medio', low: 'Bajo' };
function App() {
  const [page, setPage] = useState('welcome');
  const [companyId, setCompanyId] = useState(companies[0].id);
  const company = companies.find(c => c.id === companyId);
  const [zone, setZone] = useState('Z-B');
  const [hour, setHour] = useState(11);
  const [alerts, setAlerts] = useState([alertExample]);
  const [decision, setDecision] = useState('');
  const [reason, setReason] = useState('');
  const [workers, setWorkers] = useState([]);
  const [alias, setAlias] = useState('');
  const [role, setRole] = useState(roles[0]);
  const [ack, setAck] = useState('');
  const [voice, setVoice] = useState(false);
  const [cells, setCells] = useState(simulation.celdas);
  const [notice, setNotice] = useState('');
  function selectCompany(id) {
    if (id === companyId) return;
    const next = companies.find(c => c.id === id);
    if (!next) return;
    setCompanyId(id);
    setCells(next.hasData ? simulation.celdas : []);
    setAlerts(next.hasData ? [alertExample] : []);
    setWorkers([]);
    setDecision('');
    setReason('');
    setAck('');
    setVoice(false);
    setNotice('');
  }
  const selected = cells.find(c => c.zona === zone && c.hora === hour);
  const recommended = optimization.escenarios.find(s => s.id === optimization.recomendado);
  const speak = message => {
    if ('speechSynthesis' in window) {
      const utterance = new SpeechSynthesisUtterance(message);
      utterance.lang = 'es-CL';
      window.speechSynthesis.speak(utterance);
    }
  };
  useEffect(() => {
    if (!voice || page !== 'mobile') return;
    speak(alerts[0]?.mensaje || '');
    if (navigator.vibrate) navigator.vibrate(200);
  }, [voice, page, alerts]);
  function simulate() {
    setAlerts(old => [{ ...alertExample, id: 'DEMO-' + Date.now(), ts: new Date().toISOString() }, ...old]);
    setNotice('Alerta de ejemplo recibida.');
  }
  function register(e) {
    e.preventDefault();
    if (!alias.trim()) return;
    setWorkers(old => [...old, { id: 'W-' + String(old.length + 1).padStart(3, '0'), alias: alias.trim(), rol: role, consent: false }]);
    setAlias('');
  }
  function toggleConsent(id) {
    setWorkers(old => old.map(w => w.id === id ? { ...w, consent: !w.consent } : w));
  }
  const titles = { home: 'Inicio', risk: 'Mapa de riesgo', live: 'Monitoreo en vivo', scenarios: 'Escenarios y recomendaciones', workers: 'Trabajadores y consentimiento', mobile: 'Vista del portador', prevention: 'Interfaz del prevencionista' };
  const go = id => { setPage(id); setNotice(''); window.scrollTo({ top: 0, behavior: 'smooth' }); };
  return <div className={'shell appframe' + (page === 'welcome' ? ' welcomeview' : '')}>
    <aside className="brandrail">
      <button className="railbrand" onClick={() => go('welcome')} aria-label="gremtech, ir a la entrada">
        <img src="/helmet.svg" alt=""/><span>gremtech</span>
      </button>
    </aside>
    <main>
      {page === 'welcome' && <section className="welcome">
        <div className="welcomeinner">
          <div className="welcomekicker">GESTIÓN DE PREVENCIÓN</div>
          <h1>Acceso a la obra</h1>
          <p>Consulta el estado de la obra y las herramientas del prevencionista.</p>
          <div className="companyline">
            <label htmlFor="company-select">Empresa activa</label>
            <select id="company-select" value={companyId} onChange={e => selectCompany(e.target.value)}>
              {companies.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}
            </select>
            <strong>{company.work}</strong>
          </div>
          <button className="enterwork" onClick={() => go('home')}>Entrar a la obra <ChevronRight size={19}/></button>
        </div>
      </section>}
      {page !== 'welcome' && <>
      <header className="topbar">
        <nav aria-label="Secciones de la aplicación">
          {[['home','Inicio'], ...pages.map(([id,label]) => [id,label]), ['prevention','Prevencionista']].map(([id,label]) =>
            <button key={id} className={page === id ? 'current' : ''} onClick={() => go(id)}>{label}</button>)}
        </nav>
        <span className="topstatus"><i/> {company.name} · {company.work}</span>
      </header>
      {(page === 'home' || page === 'prevention') && <PanelPrevencionista cells={cells} alerts={alerts} go={go}
        company={company} recommendation={company.hasData ? recommendation : null} openRisk={(z, h) => { setZone(z); setHour(h); go('risk'); }}/>}
      {!company.hasData && page !== 'home' && page !== 'prevention' && <section className="content">
        <h1>{titles[page]}</h1><p>No hay datos de ejemplo para esta empresa en esta sección.</p>
        <button className="secondary" onClick={() => go('welcome')}>Cambiar empresa</button>
      </section>}
      {company.hasData && page !== 'home' && page !== 'prevention' && <section className="content">
        <div className="eyebrow">CENTRO DE OPERACIONES</div>
        <h1>{titles[page]}</h1>
        {page === 'prevention' && <>
          <p className="intro">Herramientas para revisar riesgos y gestionar la prevención de la obra.</p>
          <div className="quickgrid">{[['risk','Mapa de riesgo',Layers],['workers','Trabajadores y consentimiento',Users],['scenarios','Escenarios y recomendaciones',BarChart3],['live','Monitoreo en vivo',Radio]].map(([id,label,Icon]) =>
            <button className="quickcard" key={id} onClick={() => go(id)}><Icon size={22}/><strong>{label}</strong><ChevronRight size={18}/></button>)}</div>
        </>}
        {page === 'risk' && <>
          <p className="intro">Exposición por zona y hora de la jornada.</p>
          <div className="grid2">
            <article><h2>Zonas de la obra</h2><p className="muted">Selecciona una zona para ver su riesgo.</p>
              <div className="zones">{zones.map(z => {
                const c = cells.find(x => x.zona === z && x.hora === hour);
                const l = level(c?.indice || 0);
                return <button key={z} className={'zone ' + l + (zone === z ? ' selected' : '')} onClick={() => setZone(z)}><strong>{z}</strong><span>{labels[l]} · {fmt(c?.indice)}</span></button>;
              })}</div>
            </article>
            <article><h2>Detalle de {zone}</h2><p className="muted">{hour}:00 – {hour}:59</p>
              <div className="big">{fmt(selected?.indice)} <small>índice relativo</small></div>
              <div className="stats"><div>Caída<strong>{pct(selected?.prob_caida)}</strong></div><div>Golpe<strong>{pct(selected?.prob_golpe)}</strong></div></div>
              <p>IC 95% · {pct(selected?.ic95?.[0])} – {pct(selected?.ic95?.[1])}</p>
              <h3>Factores</h3>
              {Object.entries(selected?.aportes || {}).map(([k,v]) => <div className="factor" key={k}><span>{k.replaceAll('_',' ')}</span><b>{pct(v)}</b></div>)}
            </article>
          </div>
          <article className="heat"><h2>Mapa por horario</h2><p className="muted">Selecciona una celda para inspeccionarla.</p>
            <div className="matrix"><span></span>{Array.from({length:10},(_,i)=><span key={i}>{i+8}h</span>)}
              {zones.map(z => <React.Fragment key={z}><b>{z}</b>{Array.from({length:10},(_,i) => {
                const c = cells.find(x=>x.zona===z && x.hora===i+8);
                return <button key={i} title={z+' '+(i+8)+':00'} className={level(c?.indice || 0)+(zone===z && hour===i+8?' chosen':'')} onClick={()=>{setZone(z);setHour(i+8);}}>{fmt(c?.indice)}</button>;
              })}</React.Fragment>)}
            </div>
            <div className="legend">{Object.entries(labels).map(([k,v])=><span key={k}><i className={k}/>{v}</span>)}<small>Umbrales visuales provisionales</small></div>
          </article>
        </>}
        {page === 'live' && <>
          <p className="intro">Alertas del supervisor y estado de la cámara.</p>
          <div className="grid2"><article><h2><Camera size={20}/> Cámara</h2><div className="camera"><Camera size={38}/><span>Video censurado pendiente de conexión</span></div><p className="muted">La transmisión se integrará con visión.</p></article>
            <article><h2><AlertTriangle size={20}/> Alertas</h2><button className="primary" onClick={simulate}>Simular alerta</button>
            {alerts.map(a=><div className="alert" key={a.id}><strong>{a.mensaje}</strong><small>{a.zona} · {a.severidad}</small></div>)}</article></div>
        </>}
        {page === 'scenarios' && <>
          <p className="intro">Compara alternativas y registra la decisión del jefe de obra.</p>
          <article><h2>Comparación de escenarios</h2>
            {optimization.escenarios.map(s=><div className="scenario" key={s.id}><div><strong>{s.nombre}</strong><small>{s.id} · Atraso {fmt(s.atraso_h)} h</small></div><b>{pct(s.riesgo)}</b>{s.id===recommended.id && <span className="badge">Recomendado</span>}</div>)}
          </article>
          <article><h2>Recomendación del agente</h2><p>{recommendation.resumen}</p><p className="muted">{recommendation.explicacion}</p><p>Referencia de ejemplo · {recommendation.citas[0]?.fuente}</p>
            <label>Motivo de la decisión<textarea value={reason} onChange={e=>setReason(e.target.value)} placeholder="Escribe el motivo"/></label>
            <div className="actions">{['aprobada','rechazada'].map(d=><button key={d} disabled={!reason.trim()} className={d==='aprobada'?'primary':'secondary'} onClick={()=>setDecision(d)}>{d==='aprobada'?'Aprobar':'Rechazar'}</button>)}</div>
            {decision && <p className="success"><Check size={16}/> Decisión local {decision}</p>}
          </article>
        </>}
        {page === 'workers' && <>
          <p className="intro">Registro local de prueba con alias y roles.</p>
          <article><h2>Registrar trabajador</h2><form onSubmit={register}><label>Alias<input required value={alias} onChange={e=>setAlias(e.target.value)}/></label>
            <label>Rol<select value={role} onChange={e=>setRole(e.target.value)}>{roles.map(r=><option key={r}>{r}</option>)}</select></label>
            <button className="primary">Registrar</button></form></article>
          <article><h2>Consentimientos</h2>{workers.length===0 && <p className="muted">Aún no hay registros locales.</p>}
            {workers.map(w=><div className="scenario" key={w.id}><div><strong>{w.alias}</strong><small>{w.id} · {w.rol} · {w.consent?'Vigente':'Sin consentimiento'}</small></div><button className="secondary" onClick={()=>toggleConsent(w.id)}>{w.consent?'Revocar':'Simular consentimiento'}</button></div>)}
          </article>
        </>}
        {page === 'mobile' && <>
          <p className="intro">Vista adaptable para el navegador del portador.</p>
          <article className="mobilecard"><AlertTriangle size={36}/><h2>{alerts[0]?.mensaje}</h2><p>{alerts[0]?.zona}</p>
            <button className="secondary" onClick={()=>setVoice(!voice)}><Volume2 size={16}/> Voz y vibración {voice?'activadas':'desactivadas'}</button>
          </article>
          <article><h2>Instrucción de ejemplo</h2><p>{instructionExample.mensaje_voz}</p>
            <div className="actions">{['recibida','cumplida','no_aplica'].map(s=><button className="secondary" key={s} onClick={()=>setAck(s)}>{s}</button>)}</div>
            {ack && <p className="success">Confirmación local: {ack}</p>}
          </article>
        </>}
        {notice && <p role="status" className="success">{notice}</p>}
      </section>}
      </>}
    </main>
  </div>;
}
createRoot(document.getElementById('root')).render(<App/>);
