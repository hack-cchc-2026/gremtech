import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { AlertTriangle, Camera, ChevronRight, Volume2, LayoutDashboard, Radio, Map, Layers, Users, Smartphone, HardHat, MessagesSquare } from 'lucide-react';
import planExample from '../../docs/ejemplos/plan.json';
import observationExample from '../../docs/ejemplos/observacion.json';
import escenaEjemplo from '../../docs/ejemplos/escena.json';
import PanelPrevencionista, { consentState, StateBadge } from './PanelPrevencionista';
import { AlertReview, useAlertReviews } from './AlertReview';
import CensoredCamera from './CensoredCamera';
import RiskDelayChart from './RiskDelayChart';
import { api, apiRaw, useBackend } from './backend';
import { useEscenas } from './escenas';
import { InfoHelp } from './UiHelp';
import ObraDesdeArriba from './ObraDesdeArriba';
import MobileMenu from './MobileMenu';
import PanelAgentes from './PanelAgentes';
import PanelEpp from './PanelEpp';
import EmpresaGate, { EmpresaSelector } from './EmpresaGate';
import './ux-claridad.css';
import './style.css';
import './portada.css';
import './panel.css';
import './acceso.css';
import './obra-ui.css';
import './panel-prevencionista.css';
import './mobile-menu.css';

const pages = [['home','Inicio'], ['area','Obra desde arriba'], ['agents','Agentes'], ['live','En vivo'], ['risk','Mapa de riesgo'],
  ['scenarios','Escenarios'], ['workers','Trabajadores'], ['mobile','Vista del portador']];
const pageIcons = { home: LayoutDashboard, area: Map, agents: MessagesSquare, live: Radio, risk: Map, scenarios: Layers, workers: Users, mobile: Smartphone };
const entryActions = [
  ['area', 'Ver obra desde arriba', 'Consulta zonas, personas y solicitudes de inspección.'],
  ['risk', 'Consultar riesgos', 'Revisa el índice y los factores por zona y hora.'],
  ['live', 'Revisar alertas', 'Consulta la cámara censurada disponible y evalúa avisos.'],
  ['scenarios', 'Comparar escenarios', 'Explora el riesgo y atraso antes de decidir.']
];
const roles = ['constructor','soldador','operador_maquinaria','ingeniero','prevencionista','supervisor'];
const roleLabels = { constructor:'Constructor', soldador:'Soldador', operador_maquinaria:'Operador de maquinaria',
  ingeniero:'Ingeniero', prevencionista:'Prevencionista', supervisor:'Supervisor' };
const ackLabels = { recibida:'Recibida', cumplida:'Cumplida', no_aplica:'No aplica' };
const fmt = n => Number(n || 0).toLocaleString('es-CL', { maximumFractionDigits: 3 });
const pct = n => fmt(n * 100) + '%';
const level = n => n >= 3 ? 'high' : n >= 1.5 ? 'medium' : 'low';

function App({ empresa, empresas, onChangeEmpresa, legacy }) {
  const [page, setPage] = useState('welcome');
  const backend = useBackend(page !== 'welcome');
  const [zone, setZone] = useState('Z-B');
  const [hour, setHour] = useState(11);
  const [alias, setAlias] = useState('');
  const [role, setRole] = useState(roles[0]);
  const [reason, setReason] = useState('');
  const [notice, setNotice] = useState('');
  const [voice, setVoice] = useState(false);
  const [ack, setAck] = useState('');
  const plan = backend.plan || (empresa ? { obra: { nombre: 'Obra pendiente' }, zonas: [] } : planExample);
  const obra = plan.obra?.nombre || 'Obra activa';
  const reviews = useAlertReviews(obra, plan.obra?.fecha);
  const zones = plan.zonas || [];
  const selected = backend.cells.find(c => c.zona === zone && c.hora === hour);
  const rec = backend.recommendation;
  const connected = backend.status === 'WebSocket conectado';
  const escenasVivo = useEscenas(connected && page === 'live', undefined, backend.alerts);
  const go = id => { setPage(id); setNotice(''); window.scrollTo({ top: 0, behavior: 'smooth' }); };
  async function downloadQr(id) {
    await run(async () => {
      const response = await apiRaw('/trabajadores/' + encodeURIComponent(id) + '/qr');
      const blob = await response.blob();
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url; link.download = 'qr-' + id.replace(/[^a-zA-Z0-9_-]/g, '_') + '.png';
      document.body.appendChild(link); link.click(); link.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    }, 'QR descargado.');
  }
  useEffect(() => {
    if (backend.instruction?.accion === 'inspeccionar' && backend.instruction?.id) {
      setPage('live'); setNotice(''); window.scrollTo({ top: 0, behavior: 'smooth' });
    }
  }, [backend.instruction?.id]);
  async function run(action, success) {
    try { await action(); setNotice(success); }
    catch (e) { setNotice(e.message); }
  }
  useEffect(() => {
    if (!voice || page !== 'mobile') return;
    const message = backend.instruction?.mensaje_voz || backend.alerts[0]?.mensaje;
    if (message && 'speechSynthesis' in window) {
      const speech = new SpeechSynthesisUtterance(message);
      speech.lang = 'es-CL'; window.speechSynthesis.speak(speech);
    }
    if (message && navigator.vibrate) navigator.vibrate(200);
    return () => { if ('speechSynthesis' in window) window.speechSynthesis.cancel(); };
  }, [voice, page, backend.instruction, backend.alerts]);
  function register(e) {
    e.preventDefault();
    if (!alias.trim()) return;
    run(async () => {
      await api('/trabajadores', { method: 'POST', body: JSON.stringify({
        id: 'W-' + crypto.randomUUID(), alias: alias.trim(), rol: role, cuadrilla: null
      }) });
      await backend.refreshWorkers(); setAlias('');
    }, 'Trabajador registrado.');
  }
  function consent(w) {
    run(async () => {
      await api('/trabajadores/' + encodeURIComponent(w.id) + '/consentimiento', w.consentimiento
        ? { method: 'DELETE' }
        : { method: 'POST', body: JSON.stringify({ firmado_por: w.alias, fecha: new Date().toISOString().slice(0,10), alcance: 'Prueba local' }) });
      await backend.refreshWorkers();
    }, 'Consentimiento de prueba actualizado.');
  }
  const sendObservation = () => run(() => api('/eventos', {
    method: 'POST', body: JSON.stringify({ ...observationExample, ts: new Date().toISOString() })
  }), 'Observación del contrato enviada al backend.');
  return <div className={'shell appframe' + (page === 'welcome' ? ' welcomeview' : '')}>
    <aside className="brandrail"><button className="railbrand" onClick={()=>go('welcome')} aria-label="gremtech, volver al acceso">
      <img src="/helmet.svg" alt=""/><span>gremtech</span>
    </button></aside>
    <main>
      {page === 'welcome' ? <section className="welcome"><div className="welcomeinner">
        <div className="welcomekicker"><HardHat size={17}/> Prevención en obra</div><h1>Acceso a la obra</h1>
        <p>Desde aquí puedes revisar riesgos, atender alertas y comparar acciones para la obra.</p>
        <div className="companyline"><span>{backend.plan ? 'Obra del prototipo' : empresa ? 'Esperando plan de la empresa' : 'Obra de ejemplo · plan de referencia'}</span><strong>{obra}</strong></div>
        {!legacy && <EmpresaSelector empresas={empresas} empresa={empresa} onChange={onChangeEmpresa}/>}
        <button className="enterwork" onClick={()=>go('home')}>Entrar a la obra <ChevronRight size={19}/></button>
        <div className="entryactions" aria-label="Accesos a la aplicación">
          <p>También puedes ir directamente a</p>
          {entryActions.map(([id, label, detail]) => {
            const Icon = pageIcons[id];
            return <button type="button" key={id} onClick={() => go(id)}><Icon size={19} aria-hidden="true"/>
              <span><strong>{label}</strong><small>{detail}</small></span><ChevronRight size={16} aria-hidden="true"/></button>;
          })}
        </div>
      </div></section> : <>
        <header className="topbar"><nav aria-label="Secciones de la aplicación">{pages.map(([id,label]) => {
          const Icon = pageIcons[id];
          return <button key={id} aria-current={page===id?'page':undefined} className={page===id?'current':''} onClick={()=>go(id)}><Icon size={17} aria-hidden="true"/>{label}</button>;
        })}</nav><MobileMenu pages={pages} icons={pageIcons} current={page} onNavigate={go}/></header>
        {!legacy && <div className="empresabar"><EmpresaSelector empresas={empresas} empresa={empresa} onChange={onChangeEmpresa}/></div>}
        {legacy && <div className="empresabar">Modo de obra única · API de empresas no disponible</div>}
        <div className="connectionbar" role="status" hidden={page==='home' && !backend.error}>{backend.status} · {obra}
          {backend.error && <strong> · {backend.error}</strong>}
        </div>
        {!backend.plan && <p className="datasourcelabel">{empresa ? 'Esperando plan de la empresa' : 'Plan de ejemplo · esperando plan del backend'}</p>}
        {notice && <p className="testnotice" role="status">{notice}</p>}
        {page === 'home' && <PanelPrevencionista cells={backend.cells} alerts={backend.alerts} go={go}
          riskExample={backend.riskExample} planFallback={!backend.plan && !empresa} planPending={!backend.plan && Boolean(empresa)}
          obra={obra} zoneList={zones} connected={connected} recommendation={rec} workers={backend.workers}
          changes={backend.riskChanges} backendStatus={backend.status} backendError={backend.error} fecha={plan.obra?.fecha} reviews={reviews}
          openRisk={(z,h)=>{setZone(z);setHour(h);go('risk');}}/>}
        {page !== 'home' && <section className="content">
          {page === 'area' && <ObraDesdeArriba area={backend.area} receivedAt={backend.areaReceivedAt}
            cells={backend.cells} zones={zones} connected={connected} instruction={backend.instruction}
            allowFallbackExample={!empresa} onLive={() => go('live')}/>}
          {page === 'agents' && <PanelAgentes messages={backend.agentMessages} connected={connected} onArea={() => go('area')}/>}
          {page === 'risk' && <>
            <h1>Mapa de riesgo</h1><p className="intro">Esquema de zonas y riesgo por hora. Selecciona una celda para ver el detalle.</p>
            <p className="uisource">Origen · {backend.riskExample === true ? 'Motor en modo ejemplo' : backend.riskExample === false ? 'Motor Monte Carlo vía backend' : 'Sin datos del motor'}.</p>
            <div className="grid2"><article><h2>Zonas a las {hour}:00</h2>
              <div className="zones">{zones.map(z=>{
                const c=backend.cells.find(x=>x.zona===z.id && x.hora===hour);
                return <button key={z.id} className={'zone '+level(c?.indice)+(zone===z.id?' selected':'')} onClick={()=>setZone(z.id)}>
                  <strong>{z.id}</strong><span>{z.nombre}</span><span>{c ? fmt(c.indice) : 'Sin dato'}</span></button>;
              })}</div>
            </article><article><h2>Detalle {zone} · {hour}:00</h2>
              {selected ? <><div className="big">{fmt(selected.indice)} <small>índice relativo</small> <InfoHelp label="Índice relativo">Compara el riesgo con una referencia de 5 personas sin agravantes, cuyo índice es 1. No es un porcentaje.</InfoHelp></div>
                <div className="stats"><div>Caída<strong>{pct(selected.prob_caida)}</strong></div><div>Golpe<strong>{pct(selected.prob_golpe)}</strong></div></div>
                <p>IC 95% · {pct(selected.ic95?.[0])} – {pct(selected.ic95?.[1])} <InfoHelp label="Intervalo del 95%">Es el rango de incertidumbre informado por el motor para esta estimación.</InfoHelp></p>
                <h3>Factores</h3>{Object.entries(selected.aportes || {}).map(([k,v])=><div className="factor" key={k}><span>{k.replaceAll('_',' ')}</span><b>{pct(v)}</b></div>)}
              </> : <p>Sin medición para esta selección.</p>}
            </article></div>
            <article className="heat"><h2>Matriz zona × hora</h2><p className="muted">Selecciona una celda para ver su detalle.</p>
              <div className="matrix"><span/>{Array.from({length:10},(_,i)=><span key={i}>{i+8}h</span>)}
                {zones.map(z=><React.Fragment key={z.id}><b>{z.id}</b>{Array.from({length:10},(_,i)=>{
                  const c=backend.cells.find(x=>x.zona===z.id && x.hora===i+8);
                  return <button key={i} className={(c?level(c.indice):'')+(zone===z.id && hour===i+8?' chosen':'')}
                    onClick={()=>{setZone(z.id);setHour(i+8);}}>{c ? fmt(c.indice) : '—'}</button>;
                })}</React.Fragment>)}
              </div><p className="muted">Los umbrales de color son provisionales.</p>
            </article>
          </>}
          {page === 'live' && <>
            <h1>Monitoreo en vivo</h1><p className="intro">Consulta la transmisión censurada disponible y revisa los avisos enviados por el backend.</p>
            {backend.instruction?.accion === 'inspeccionar' && <aside className="areainspection" role="status">
              <strong>Inspección solicitada · {backend.instruction.zona}</strong><p>{backend.instruction.motivo || backend.instruction.mensaje_voz}</p>
            </aside>}
            <div className="grid2"><article><h2><Camera size={20}/> Cámara</h2><CensoredCamera/></article>
              <article><h2><AlertTriangle size={20}/> Alertas</h2>
                {!empresa && <button className="primary" onClick={sendObservation}>Enviar observación de ejemplo</button>}
                {backend.alerts.map(a=><AlertReview key={a.id} alert={a} reviews={reviews} escenas={escenasVivo.escenas}/>)}
                {!backend.alerts.length && <p>Sin alertas recibidas.</p>}
              </article></div>
            <PanelEpp observation={backend.observation} receivedAt={backend.observationReceivedAt} connected={connected}/>
          </>}
          {page === 'scenarios' && <>
            <h1>Escenarios y recomendaciones</h1><p className="intro">Genera una recomendación para comparar el riesgo estimado con el atraso y registrar una decisión.</p>
            <button className="primary" onClick={()=>run(()=>backend.createRecommendation(),'Recomendación generada.')}>Generar recomendación</button>
            <RiskDelayChart recommendations={backend.recommendations} current={rec}/>
            <article><h2>Recomendación {rec?.es_ejemplo && <span className="datasourcelabel">Ejemplo</span>}</h2>{rec ? <>
              <p>{rec.resumen}</p><p>{rec.explicacion}</p>
              <p>Escenario {rec.escenario?.nombre} · Atraso {fmt(rec.escenario?.atraso_h)} h</p>
              {(rec.citas || []).map((c,i)=><p key={i}>{c.fuente} · {c.referencia}</p>)}
              <label>Motivo<textarea value={reason} onChange={e=>setReason(e.target.value)}/></label>
              <div className="actions">{['aprobada','rechazada'].map(d=><button className="secondary" key={d}
                disabled={!reason.trim() || rec.estado!=='borrador'} onClick={()=>run(()=>backend.decide(d,reason),'Decisión enviada.')}>
                {d==='aprobada'?'Aprobar':'Rechazar'}</button>)}</div>
              <p>Estado · {rec.estado}</p>
            </> : <p>Genera una recomendación para revisarla.</p>}</article>
          </>}
          {page === 'workers' && <>
            <h1>Trabajadores y consentimiento</h1>
            <article><form onSubmit={register}><label>Alias<input required value={alias} onChange={e=>setAlias(e.target.value)}/></label>
              <label>Rol<select value={role} onChange={e=>setRole(e.target.value)}>{roles.map(r=><option key={r} value={r}>{roleLabels[r] || r}</option>)}</select></label>
              <button className="primary">Registrar</button></form></article>
            {backend.workers.map(w=><article className="scenario" key={w.id}><div><strong>{w.alias}</strong><small>{w.id} · {roleLabels[w.rol] || w.rol}</small><StateBadge state={consentState(w)}/></div>
              <div className="actions"><button className="secondary" onClick={()=>consent(w)}>{w.consentimiento?'Revocar':'Registrar consentimiento de prueba'}</button>
                <button className="secondary" type="button" onClick={() => downloadQr(w.id)}>Descargar QR</button></div>
            </article>)}
          </>}
          {page === 'mobile' && <>
            <h1>Vista del portador</h1><article className="mobilecard"><AlertTriangle size={32}/>
              <h2>{backend.alerts[0]?.mensaje || 'Sin alertas'}</h2>
              <button className="secondary" onClick={()=>setVoice(!voice)}><Volume2 size={16}/> Voz y vibración {voice?'activadas':'desactivadas'}</button>
            </article><article><h2>Instrucción</h2><p>{backend.instruction?.mensaje_voz || 'Aquí aparecerán las instrucciones aprobadas por el jefe de obra, como restringir el acceso a una zona.'}</p>
              <div className="actions">{['recibida','cumplida','no_aplica'].map(s=><button className="secondary" key={s} disabled={!backend.instruction?.id}
                onClick={()=>run(async()=>{await api('/instrucciones/'+backend.instruction.id+'/acuse',{method:'POST',body:JSON.stringify({estado:s})});setAck(s);},'Acuse enviado.')}>{ackLabels[s]}</button>)}</div>
              {ack && <p>{ackLabels[ack]}</p>}
            </article>
          </>}
        </section>}
      </>}
    </main>
  </div>;
}
// Ruta de prueba sin backend: #simulacion-demo reproduce la escena de docs/ejemplos/escena.json
// con el componente 3D (SimulacionPeligro + sim3d). El ejemplo no trae `id`; se le da uno fijo.
class FalloDemo extends React.Component {
  state = { error: null };
  static getDerivedStateFromError(error) { return { error }; }
  render() { return this.state.error ? <p role="alert">La simulación falló: {String(this.state.error.message || this.state.error)}</p> : this.props.children; }
}
// Carga diferida: three y cannon (~660 kB) solo bajan al abrir la ruta de prueba o una simulación.
const SimulacionPeligro = React.lazy(() => import('./SimulacionPeligro'));
const escenaDemo = { id: 'E-DEMO', ...escenaEjemplo };
function Raiz() {
  const [hash, setHash] = useState(window.location.hash);
  useEffect(() => {
    const f = () => setHash(window.location.hash);
    window.addEventListener('hashchange', f);
    return () => window.removeEventListener('hashchange', f);
  }, []);
  return hash === '#simulacion-demo'
    ? <div style={{ padding: 16 }}>
        <p><a href="#">Volver a la app</a></p>
        <FalloDemo><React.Suspense fallback={<p>Cargando simulación…</p>}><SimulacionPeligro escena={escenaDemo}/></React.Suspense></FalloDemo>
      </div>
    : <EmpresaGate>{scope => <App key={scope.empresa || 'legacy'} {...scope}/>}</EmpresaGate>;
}
createRoot(document.getElementById('root')).render(<Raiz/>);
