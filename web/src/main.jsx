import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { BellRing, Check, CheckCheck, CircleMinus, Dices, Download, FlaskConical, ListChecks, Plus, Volume2 } from 'lucide-react';
import planExample from '../../docs/ejemplos/plan.json';
import observationExample from '../../docs/ejemplos/observacion.json';
import escenaEjemplo from '../../docs/ejemplos/escena.json';
import PanelPrevencionista, { StateBadge } from './PanelPrevencionista';
import { alertasPendientes, consentState, tareasDelDia } from './pendientes.js';
import { BarraInferior, MenuAlertas, MenuPendientes } from './Accesos';
import Agente from './Agente';
import PlanoObra, { DibujoZona } from './PlanoObra';
import { Marca } from './Logo';
import { useAlertReviews } from './AlertReview';
import CamaraEnVivo from './CamaraEnVivo';
import AlertasLista from './AlertasLista';
import PlanResumen, { AccesoPlan } from './PlanResumen';
import { PictogramaRol, SimboloRol, roleLabels, roles } from './Roles';
import { personajeLibre } from './personajes.js';
import VentanaCamara from './VentanaCamara';
import RiskDelayChart from './RiskDelayChart';
import { api, apiRaw, useBackend } from './backend';
import { useEscenas } from './escenas';
import { InfoHelp } from './UiHelp';
import Bienvenida from './Bienvenida';
import { Aviso, BarraObra, Estado, Nivel } from './Guia';
import Slides from './Slides';
import { Umbrales } from './RiskGuide';
import { pageIcons, pages, pagesSuperiores, secciones } from './secciones';
import { errorAmable, estadoConexion, estadoRecomendacion, factoresDe, fraseIndice, nivelRiesgo } from './mensajes.js';
import ObraDesdeArriba from './ObraDesdeArriba';
import MobileMenu from './MobileMenu';
import PanelAgentes from './PanelAgentes';
import PanelEpp from './PanelEpp';
import PanelMetricas from './PanelMetricas';
import EmpresaGate from './EmpresaGate';
import './ux-claridad.css';
import './style.css';
import './portada.css';
import './panel.css';
import './acceso.css';
import './obra-ui.css';
import './panel-prevencionista.css';
import './mobile-menu.css';
import './experiencia.css';
import './slides.css';
import './interaccion.css';

const ackLabels = { recibida:'Recibida', cumplida:'Cumplida', no_aplica:'No aplica' };
const ackHelp = { recibida:'Leí la instrucción', cumplida:'Ya hice lo que pide', no_aplica:'No corresponde a mi trabajo' };
const ackIcons = { recibida: Check, cumplida: CheckCheck, no_aplica: CircleMinus };
const fmt = n => Number(n || 0).toLocaleString('es-CL', { maximumFractionDigits: 3 });
const pct = n => fmt(n * 100) + '%';
const level = n => n >= 3 ? 'high' : n >= 1.5 ? 'medium' : 'low';

const Factores = ({ items }) => <ul className="factores">{items.map(f => <li key={f.clave}><div><strong>{f.nombre}</strong><span>{f.consejo}</span></div>
  <b>{pct(f.valor)}</b><i aria-hidden="true"><i style={{ width: Math.min(100, f.valor * 100) + '%' }}/></i></li>)}</ul>;

function App({ empresa, empresas, onChangeEmpresa, legacy }) {
  const [page, setPage] = useState('welcome');
  const backend = useBackend(page !== 'welcome');
  const [zone, setZone] = useState('Z-B');
  const [hour, setHour] = useState(11);
  const [alias, setAlias] = useState('');
  const [role, setRole] = useState(roles[0]);
  const [reason, setReason] = useState('');
  const [notice, setNotice] = useState(null);
  const [destino, setDestino] = useState(null);
  const [voice, setVoice] = useState(false);
  const [ack, setAck] = useState('');
  const [planAbierto, setPlanAbierto] = useState(false);
  const plan = backend.plan || (empresa ? { obra: { nombre: 'Obra pendiente' }, zonas: [] } : planExample);
  const obra = plan.obra?.nombre || 'Obra activa';
  const reviews = useAlertReviews(obra, plan.obra?.fecha);
  const vistas = useAlertReviews(obra, plan.obra?.fecha, 'vistas');
  const [pantalla, setPantalla] = useState('');
  const zones = plan.zonas || [];
  const selected = backend.cells.find(c => c.zona === zone && c.hora === hour);
  const zoneName = zones.find(z => z.id === zone)?.nombre || zone;
  const rec = backend.recommendation;
  const connected = backend.status === 'WebSocket conectado';
  const escenasVivo = useEscenas(connected && page === 'live', undefined, backend.alerts);
  const go = (id, ancla, item) => { setPage(id); setNotice(null); setDestino({ id, ancla, item }); };
  const abrirRiesgo = (z, h) => { setZone(z); setHour(h); go('risk', 'detalle'); };
  const tareas = tareasDelDia({ alerts: backend.alerts, reviews, cells: backend.cells, zones, workers: backend.workers, hour, connected,
    loading: estadoConexion(backend.status).clave === 'cargando' });
  const abrirTarea = t => t.id === 'alertas' ? go('live', 'alertas') : t.id === 'factores' && t.zona ? abrirRiesgo(t.zona, hour)
    : ['factores', 'recorrido'].includes(t.id) ? go('risk') : go('workers');
  // Al cambiar de sección se vuelve arriba y el foco pasa al contenido. `destino.ancla` indica la pantalla inicial.
  useEffect(() => {
    if (!destino) return;
    window.scrollTo(0, 0);
    document.getElementById('contenido')?.focus({ preventScroll: true });
  }, [destino]);
  useEffect(() => { document.title = (secciones[page] ? secciones[page].label + ' | ' : '') + 'Gremtech'; }, [page]);
  async function downloadQr(id) {
    await run(async () => {
      const response = await apiRaw('/trabajadores/' + encodeURIComponent(id) + '/qr');
      const blob = await response.blob();
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url; link.download = 'qr-' + id.replace(/[^a-zA-Z0-9_-]/g, '_') + '.png';
      document.body.appendChild(link); link.click(); link.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    }, 'El código QR quedó en tus descargas. Imprímelo y entrégalo a la persona.');
  }
  useEffect(() => {
    // La instrucción de inspección lleva al terreno, pero no se saca de su pantalla a quien está viendo la obra
    // desde afuera (zonas, riesgo, agentes): ahí el aviso aparece sobre el video y el botón «Ir a En vivo» lo abre.
    if (backend.instruction?.accion === 'inspeccionar' && backend.instruction?.id && !['area', 'risk', 'agents', 'home'].includes(page)) {
      go('live');
    }
  }, [backend.instruction?.id]);
  async function run(action, success) {
    try { await action(); setNotice({ texto: success }); return true; }
    catch (e) { setNotice({ error: true, texto: errorAmable(e.message), detalle: e.message }); return false; }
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
        alias: alias.trim(), rol: role, cuadrilla: null
      }) });
      await backend.refreshWorkers(); setAlias('');
    }, 'La persona quedó registrada. El siguiente paso es registrar su consentimiento.');
  }
  function usarPersonaje() {
    const p = personajeLibre(backend.workers, Math.random, alias);
    setAlias(p.alias); setRole(p.rol);
  }
  useEffect(() => { if (page === 'workers' && !alias && backend.workers.length) usarPersonaje(); }, [page, backend.workers.length]);
  function consent(w) {
    run(async () => {
      await api('/trabajadores/' + encodeURIComponent(w.id) + '/consentimiento', w.consentimiento
        ? { method: 'DELETE' }
        : { method: 'POST', body: JSON.stringify({ firmado_por: w.alias, fecha: new Date().toISOString().slice(0,10), alcance: 'Prueba local' }) });
      await backend.refreshWorkers();
    }, w.consentimiento ? 'El consentimiento fue revocado. La persona volverá a verse censurada en la cámara.' : 'El consentimiento de prueba quedó registrado.');
  }
  const sendObservation = () => run(() => api('/eventos', {
    method: 'POST', body: JSON.stringify({ ...observationExample, ts: new Date().toISOString() })
  }), 'La observación de ejemplo fue enviada. Si genera avisos, aparecerán en la lista.');
  return <div className={'shell appframe' + (page === 'welcome' ? ' welcomeview' : '')}>
    <a className="saltar" href="#contenido" onClick={e => { e.preventDefault(); document.getElementById('contenido')?.focus(); }}>Ir al contenido</a>
    {page !== 'welcome' && <aside className="brandrail"><Marca inversa etiqueta="gremtech, volver a la bienvenida" onClick={()=>go('welcome')}/></aside>}
    <main>
      {page !== 'welcome' && <>
        <header className="topbar"><nav aria-label="Secciones de la aplicación">{pagesSuperiores.map(([id,label]) => {
          const Icon = pageIcons[id];
          return <button key={id} title={secciones[id].resumen} aria-current={page===id?'page':undefined} className={page===id?'current':''} onClick={()=>go(id)}><Icon size={17} aria-hidden="true"/>{label}</button>;
        })}</nav><MobileMenu pages={pages} icons={pageIcons} current={page} onNavigate={go}/>
          <div className="topacciones"><AccesoPlan rec={rec} onAbrir={() => setPlanAbierto(true)}/>
            <MenuPendientes tareas={tareas} onTarea={abrirTarea}/>
            <MenuAlertas pendientes={alertasPendientes(backend.alerts, reviews, vistas)} reviews={reviews} connected={connected} onAbrir={id => go('live', 'alertas', id)}/></div></header>
        <BarraObra obra={obra} fecha={plan.obra?.fecha} backend={backend} empresa={empresa} empresas={empresas}
          onChangeEmpresa={onChangeEmpresa} legacy={legacy}/>
      </>}
      <div id="contenido" tabIndex={-1}>
      {page === 'welcome' && <Bienvenida go={go} empresa={empresa} empresas={empresas}
        onChangeEmpresa={onChangeEmpresa} legacy={legacy}/>}
      {page === 'home' && <PanelPrevencionista cells={backend.cells} alerts={backend.alerts} go={go}
        obra={obra} zoneList={zones} connected={connected} recommendation={rec}
        changes={backend.riskChanges} backendStatus={backend.status} fecha={plan.obra?.fecha} reviews={reviews}
        planPending={!backend.plan && Boolean(empresa)} openRisk={abrirRiesgo}/>}
      {page !== 'home' && page !== 'welcome' && <section className="content">
        {page === 'area' && <ObraDesdeArriba area={backend.area} receivedAt={backend.areaReceivedAt}
          cells={backend.cells} zones={zones} connected={connected} instruction={backend.instruction} mensajesAgente={backend.agentMessages}
          allowFallbackExample={!empresa} onLive={() => go('live')} go={go} destino={destino}
          alerts={backend.alerts} trabajadores={backend.workers} horaRiesgo={hour} onHoraRiesgo={setHour}/>}
        {page === 'metrics' && <PanelMetricas/>}
        {page === 'agents' && <PanelAgentes messages={backend.agentMessages} historial={backend.agentHistory} connected={connected} go={go} destino={destino}/>}
        {page === 'risk' && <Slides id="risk" go={go} destino={destino} slides={[
          { id: 'zonas', titulo: 'Plano de riesgo', ayuda: 'Cada recinto es una zona del plan de trabajo. Es un esquema: no indica tamaño ni ubicación real. El color y la etiqueta muestran el nivel estimado para la hora elegida.',
            extra: <label className="campohora">Hora<select value={hour} onChange={e=>setHour(Number(e.target.value))}>
              {Array.from({length:10},(_,i)=><option key={i} value={i+8}>{i+8}:00</option>)}</select></label>,
            contenido: ir => zones.length ? <PlanoObra zonas={zones} celdas={backend.cells} hora={hour} elegida={zone} obra={obra} onElegir={id=>{setZone(id);ir('detalle');}}/>
            : <Estado titulo="Todavía no hay zonas">Aparecerán cuando se cargue el plan de la obra.</Estado> },
          { id: 'detalle', titulo: 'Por qué tiene ese riesgo', ayuda: 'El porcentaje muestra cuánto del riesgo estimado se explica por cada factor. Lo que falta para llegar a 100% es el riesgo base del trabajo.',
            extra: <span className="slidecontexto">{zoneName} · {hour}:00</span>,
            contenido: selected ? <div className="detallezona">
              <div className="indice"><strong>{fmt(selected.indice)}</strong><div><Nivel indice={selected.indice}/><span>{fraseIndice(selected)}</span></div>
                <InfoHelp label="Índice de riesgo">Compara esta zona con una referencia: 5 personas trabajando sin factores que agraven el riesgo, cuyo índice es 1. Un índice de 2 es el doble de esa referencia. No es un porcentaje.</InfoHelp>
                <span className="indicedibujo"><DibujoZona nombre={zoneName}/></span></div>
              {factoresDe(selected).length ? <><Factores items={factoresDe(selected).slice(0, 3)}/>
                {factoresDe(selected).length > 3 && <details className="masdetalle"><summary>Ver los otros factores ({factoresDe(selected).length - 3})</summary><Factores items={factoresDe(selected).slice(3)}/></details>}</> : <p>No hay factores adicionales informados para esta zona y hora.</p>}
              <details className="masdetalle"><summary>Ver probabilidad estimada</summary>
                <dl className="probabilidades"><div><dt>Caída</dt><dd>{pct(selected.prob_caida)}</dd></div><div><dt>Golpe</dt><dd>{pct(selected.prob_golpe)}</dd></div>
                  {selected.ic95?.length === 2 && <div><dt>Rango estimado total</dt><dd>{pct(selected.ic95[0])} a {pct(selected.ic95[1])}</dd></div>}</dl>
                <p className="muted">Es la posibilidad de un incidente en esta zona y hora, según el modelo. No indica que vaya a ocurrir. El rango muestra la incertidumbre (intervalo del 95%).</p></details>
            </div> : <Estado titulo="Sin medición para esta hora">Elige otra hora o espera a que llegue el cálculo de riesgo.</Estado> },
          { id: 'jornada', titulo: 'Toda la jornada', ayuda: 'Cada fila es una zona y cada columna es una hora. El número es el índice de riesgo. Pulsa una casilla para ver su explicación.',
            contenido: ir => <div className="heat"><Umbrales/>
              <div className="matrixscroll"><div className="matrix"><span/>{Array.from({length:10},(_,i)=><span key={i}>{i+8}:00</span>)}
                {zones.map(z=><React.Fragment key={z.id}><b title={z.nombre}>{z.id}</b>{Array.from({length:10},(_,i)=>{
                  const c=backend.cells.find(x=>x.zona===z.id && x.hora===i+8);
                  return <button type="button" key={i} className={(c?level(c.indice):'')+(zone===z.id && hour===i+8?' chosen':'')} aria-pressed={zone===z.id && hour===i+8}
                    aria-label={z.nombre + ', ' + (i+8) + ':00, ' + (c ? 'índice ' + fmt(c.indice) + ', riesgo ' + nivelRiesgo(c.indice) : 'sin medición')}
                    onClick={()=>{setZone(z.id);setHour(i+8);ir('detalle');}}>{c ? fmt(c.indice) : '—'}</button>;
                })}</React.Fragment>)}
              </div></div><p className="muted">Límites orientativos. Un índice bajo no garantiza que la zona sea segura.</p></div> }
        ]}/>}
        {page === 'live' && <Slides id="live" go={go} destino={destino} onPantalla={setPantalla}
          aviso={backend.instruction?.accion === 'inspeccionar' && <aside className="areainspection" role="status"><ListChecks size={24} aria-hidden="true"/>
            <div><strong>Te piden inspeccionar la zona {backend.instruction.zona}</strong><p>{backend.instruction.motivo || backend.instruction.mensaje_voz}</p></div>
            <button type="button" onClick={()=>go('mobile','instruccion')}>Responder</button></aside>}
          slides={[
          { id: 'camara', titulo: 'Cámara', ayuda: 'La imagen llega censurada para proteger la identidad de las personas. Solo se ve sin censura a quien tiene un consentimiento vigente.', contenido: <CamaraEnVivo observation={backend.observation} receivedAt={backend.observationReceivedAt} alerts={backend.alerts}
            zones={zones} workers={backend.workers} cells={backend.cells} hour={hour} go={go}/> },
          { id: 'alertas', titulo: 'Alertas', ayuda: 'Avisos que creó el sistema. Revisa cada uno y decide si requiere atención.',
            extra: !empresa && <button type="button" className="secondary" onClick={sendObservation} title="Envía una observación de ejemplo, como si viniera de la cámara"><FlaskConical size={17} aria-hidden="true"/> Probar con un ejemplo</button>,
            contenido: backend.alerts.length ? <AlertasLista alerts={backend.alerts} reviews={reviews} vistas={vistas} zones={zones} escenas={escenasVivo.escenas}
              obra={obra} pedido={destino} onVer={id => { if (!vistas.values[id]) vistas.save(id, true); }}/>
              : <Estado titulo={connected ? 'No hay alertas por ahora' : 'Aún no podemos mostrar alertas'}>{connected
                ? 'Si el sistema detecta algo, aparecerá aquí. Mantén la revisión en terreno.' : 'Aparecerán cuando se recupere la conexión con la obra.'}</Estado> },
          { id: 'epp', titulo: 'Elementos de protección', ayuda: '«Detectado»: la cámara ve el elemento. «Parece faltar»: ve que no lo lleva puesto. «No se alcanza a ver»: está tapado o lejos, y no significa que falte.',
            contenido: <PanelEpp observation={backend.observation} receivedAt={backend.observationReceivedAt} connected={connected} criterios={backend.eppCriteria} trabajadores={backend.workers}/> }
        ]}/>}
        {page === 'scenarios' && <Slides id="scenarios" go={go} destino={destino} slides={[
          { id: 'pedir', titulo: 'Pide una propuesta', contenido: ir => <div className="slidecentro"><p>Buscamos un cambio de horario que baje el riesgo. Nada cambia hasta que tú lo apruebes.</p>
            <button type="button" className="botonprincipal" onClick={async()=>{ if (await run(()=>backend.createRecommendation(),'La recomendación está lista. Compárala y decide.')) ir('comparar'); }}>Generar recomendación</button></div> },
          { id: 'comparar', titulo: 'Compara riesgo y atraso', ayuda: 'Cada punto es una recomendación. Más abajo, menos riesgo. Más a la izquierda, menos atraso. El riesgo es la probabilidad estimada de al menos un incidente en la jornada. El atraso son las horas adicionales respecto del plan actual.',
            contenido: <RiskDelayChart recommendations={backend.recommendations} current={rec}/> },
          { id: 'decidir', titulo: 'Decide', ayuda: '«Aprobar» envía las instrucciones al equipo en terreno, si la recomendación las incluye. «Rechazar» guarda tu decisión y no envía nada.',
            extra: rec?.es_ejemplo && <span className="etiquetaejemplo">Ejemplo</span>,
            contenido: ir => rec ? <div className="decision"><div>
              <p className="decisionestado">{rec.escenario?.nombre} <span className={'statebadge state-' + (rec.estado === 'aprobada' ? 'vigente' : rec.estado === 'rechazada' ? 'sin-datos' : 'pendiente')}><i aria-hidden="true"/>{estadoRecomendacion[rec.estado] || rec.estado}</span></p>
              <p>{rec.resumen}</p>
              <p><b>Atraso estimado:</b> {Number.isFinite(rec.escenario?.atraso_h) ? fmt(rec.escenario.atraso_h) + ' horas' : 'sin dato'}</p>
              {(rec.explicacion || rec.citas?.length > 0) && <details className="masdetalle"><summary>Ver explicación y fuentes</summary><p>{rec.explicacion}</p>
                {rec.citas?.length > 0 && <ul className="fuentes">{rec.citas.map((c,i)=><li key={i}>{c.fuente} · {c.referencia}</li>)}</ul>}</details>}
              </div><div className="decisionforma">
                {rec.estado === 'borrador' ? <>
                  <label>¿Por qué tomas esta decisión?<textarea value={reason} onChange={e=>setReason(e.target.value)} placeholder="Escribe el motivo para poder decidir"/></label>
                  <div className="decisionbotones">{['aprobada','rechazada'].map(d=><button type="button" className={d==='aprobada'?'botonprincipal':'secondary'} key={d}
                    disabled={!reason.trim()} onClick={()=>run(()=>backend.decide(d,reason), d==='aprobada' ? 'La recomendación fue aprobada.' : 'La recomendación fue rechazada.')}>
                    {d==='aprobada'?'Aprobar':'Rechazar'}</button>)}</div>
                </> : <Estado tono="listo" titulo={'Recomendación ' + (estadoRecomendacion[rec.estado] || rec.estado || 'sin estado').toLowerCase()}>Puedes generar otra si cambian las condiciones.</Estado>}
            </div></div> : <Estado titulo="Todavía no hay una propuesta" accion={<button type="button" className="secondary" onClick={()=>ir('pedir')}>Pedir una propuesta</button>}/> }
        ]}/>}
        {page === 'workers' && <Slides id="workers" go={go} destino={destino} slides={[
          { id: 'personas', titulo: 'Personas registradas', extra: <span className="conteo">{backend.workers.length}</span>, contenido: <>
            {!backend.workers.length && <Estado titulo={connected ? 'Aún no hay personas registradas' : 'Aún no podemos mostrar los registros'}>{connected ? 'Agrega a la primera en la pantalla siguiente.' : 'Aparecerán cuando se recupere la conexión con la obra.'}</Estado>}
            <div className="listatrabajadores">{backend.workers.map(w=><div className="trabajador" key={w.id}><SimboloRol rol={w.rol} size={18}/><div><strong title={w.id}>{w.alias}</strong><small>{roleLabels[w.rol] || w.rol}</small></div><StateBadge state={consentState(w)}/>
              <div className="actions"><button className="secondary" type="button" onClick={()=>consent(w)}>{w.consentimiento?'Revocar consentimiento':'Registrar consentimiento de prueba'}</button>
                <button className="secondary" type="button" onClick={() => downloadQr(w.id)}><Download size={17} aria-hidden="true"/> Descargar QR</button></div>
            </div>)}</div>
            <div className="registrarcentro"><button type="button" className="botonregistrar" onClick={() => go('workers', 'registrar')}><Plus size={19} aria-hidden="true"/> Registrar trabajador</button></div></> },
          { id: 'registrar', titulo: 'Registrar a una persona', contenido: <form className="slideform" onSubmit={register}>
              <label>Nombre corto o apodo<span className="aliasfila"><input required value={alias} onChange={e=>setAlias(e.target.value)} aria-describedby="ayuda-alias"/>
                <button type="button" className="secondary" onClick={usarPersonaje} title="Elige un personaje que aún no esté registrado"><Dices size={17} aria-hidden="true"/> Otro personaje</button></span></label>
              <p id="ayuda-alias" className="muted">Para la demostración usamos personajes. En obra, un apodo; nunca el RUT.</p>
              <fieldset className="rolesgrid"><legend>Rol en la obra</legend>{roles.map(r=><label key={r} className={'rolopcion' + (role===r ? ' elegido' : '')}>
                <input type="radio" name="rol" value={r} checked={role===r} onChange={()=>setRole(r)}/><PictogramaRol rol={r}/></label>)}</fieldset>
              <div className="registrarcentro"><button className="botonregistrar"><Plus size={19} aria-hidden="true"/> Registrar trabajador</button></div></form> },
          { id: 'consentimiento', titulo: 'Qué significa el consentimiento', ayuda: 'El código QR permite que la cámara reconozca a la persona registrada y su rol.', contenido: <ul className="significados">
              <li><StateBadge state="Vigente"/><span>Aceptó. La cámara puede mostrarla sin censura.</span></li>
              <li><StateBadge state="Pendiente"/><span>Aún no firma. Se ve censurada.</span></li>
              <li><StateBadge state="Revocado"/><span>Retiró su permiso. Se ve censurada.</span></li></ul> }
        ]}/>}
        {page === 'mobile' && <Slides id="mobile" go={go} destino={destino} slides={[
          { id: 'aviso', titulo: 'Último aviso', contenido: <div className={'mobilecard' + (backend.alerts[0] ? '' : ' sinaviso')}><BellRing size={44} aria-hidden="true"/>
            <p className="avisogrande">{backend.alerts[0]?.mensaje || 'No hay avisos por ahora'}</p>
            <button type="button" className="secondary" aria-pressed={voice} onClick={()=>setVoice(!voice)}><Volume2 size={18} aria-hidden="true"/> {voice?'Desactivar':'Activar'} voz y vibración</button></div> },
          { id: 'instruccion', titulo: 'Instrucción', contenido: backend.instruction ? <>
            <p className="instruccion">{backend.instruction.mensaje_voz || backend.instruction.motivo || 'Instrucción sin detalle.'}</p>
            <div className="acuses">{['recibida','cumplida','no_aplica'].map(s=>{const Icon = ackIcons[s]; return <button type="button" key={s} aria-pressed={ack===s} disabled={!backend.instruction?.id}
              onClick={()=>run(async()=>{await api('/instrucciones/'+backend.instruction.id+'/acuse',{method:'POST',body:JSON.stringify({estado:s})});setAck(s);},'Tu respuesta fue enviada: ' + ackLabels[s].toLowerCase() + '.')}><Icon size={26} aria-hidden="true"/><strong>{ackLabels[s]}</strong><small>{ackHelp[s]}</small></button>;})}</div>
            {ack && <p role="status">Última respuesta enviada: <b>{ackLabels[ack]}</b></p>}</>
            : <Estado tono="listo" titulo="No tienes instrucciones pendientes">Aquí podrás responderlas con un toque.</Estado> }
        ]}/>}
      </section>}
      </div>
    </main>
    {page !== 'welcome' && <><BarraInferior page={page} pantalla={pantalla} go={go}/><VentanaCamara page={page}/><Agente page={page} destino={destino} go={go}/></>}
    {page !== 'welcome' && <PlanResumen abierto={planAbierto} onCerrar={() => setPlanAbierto(false)} rec={rec} recs={backend.recommendations}
      cells={backend.cells} alerts={backend.alerts} zones={zones} tareas={plan.tareas || []} obra={obra} fecha={plan.obra?.fecha} go={go}
      onGenerar={() => run(() => backend.createRecommendation(), 'El plan recomendado está listo.')}/>}
    <Aviso aviso={notice} onClose={() => setNotice(null)}/>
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
