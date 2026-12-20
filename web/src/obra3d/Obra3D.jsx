import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Box, ChevronLeft, ChevronRight, EyeOff, Film, Radio, TriangleAlert, Video } from 'lucide-react';
import { Estado, Nivel } from '../Guia';
import { factores, factoresDe, nivelRiesgo } from '../mensajes.js';
import { areaHazardName } from '../areaData';
import { camaras, recorridosTrabajadores, recorridosPeatones, ubicarZonas } from './zonas3d';
import { asignarConsentimientos, resumenCensura } from './censura3d';
import { estadoPeligros, peligrosDeZona } from './peligros3d';
import { crearObra3D, webglDisponible } from './escena3d';
import './obra-3d.css';

const numero = (n, opciones) => Number.isFinite(n) ? n.toLocaleString('es-CL', opciones) : '—';
const prob = n => numero(n, { maximumSignificantDigits: 3 });
const pct = n => Math.max(1, Math.round(n * 100)) + ' %';
const horaDe = ts => typeof ts === 'string' && ts.length >= 16 ? ts.slice(11, 16) + ' h' : '';
const dos = n => String(n).padStart(2, '0');
const relojCamara = d => `${dos(d.getDate())}-${dos(d.getMonth() + 1)}-${d.getFullYear()} ${dos(d.getHours())}:${dos(d.getMinutes())}:${dos(d.getSeconds())}`;
const fechaHora = ts => typeof ts === 'string' && ts.length >= 16 ? ts.slice(0, 10).split('-').reverse().join('-') + ' ' + ts.slice(11, 16) + ' h' : '';

// Escena 3D simulada de la obra. Los niveles de riesgo y las alertas son los datos reales que llegan del backend
// (o el ejemplo, cuando así se indica); el terreno, las máquinas y las personas son solo una representación.
// `ejemplo`: el riesgo viene del ejemplo del motor. `observacionEjemplo`: lo observado desde arriba es de ejemplo.
// `trabajadores`: los del backend (con `consentimiento`); solo se usa si cada uno tiene o no consentimiento vigente.
export default function Obra3D({ zonas, celdas, hora, alertas, ejemplo, observacionEjemplo = ejemplo, trabajadores, elegida, onElegir, onDetalle, onLive, onVideos }) {
  const caja = useRef(null), api = useRef(null), etiquetas = useRef(new Map()), etiquetasPeligro = useRef(new Map()), elegir = useRef(onElegir);
  elegir.current = id => elegirZona(id);
  // Abre en la vista general «Obra en 3D». Si se llegó eligiendo una zona en el plano, se acerca a ella.
  const [camara, setCamara] = useState('general');
  const camaraInicial = useRef(camara);
  const enfocarAlIniciar = useRef(Boolean(elegida));
  const [ahora, setAhora] = useState(() => new Date());
  const [verPeligros, setVerPeligros] = useState(true);
  // Áreas de peligro: encendidas solo si el motor dice que su factor aporta riesgo en su zona a esta hora.
  const peligros = useMemo(() => estadoPeligros(celdas, hora), [celdas, hora]);
  const activos = peligros.filter(p => p.activo).length;
  const consentimientos = useMemo(() => asignarConsentimientos(recorridosTrabajadores.length, trabajadores), [trabajadores]);
  const censura = useMemo(() => resumenCensura([...consentimientos.personas, ...recorridosPeatones.map(() => ({ tipo: 'peaton' }))]), [consentimientos]);
  const reales = Array.isArray(trabajadores) ? trabajadores : [];
  const vigentes = reales.filter(w => w.consentimiento === true).length;
  const [sinWebgl, setSinWebgl] = useState(() => !webglDisponible());
  const alertasReales = ejemplo ? [] : (Array.isArray(alertas) ? alertas : []);
  const ubicadas = useMemo(() => ubicarZonas(zonas).map(z => {
    const celda = (celdas || []).find(c => c.zona === z.id && c.hora === hora) || null;
    return { ...z, celda, nivel: nivelRiesgo(celda?.indice), alertasZona: alertasReales.filter(a => a.zona === z.id) };
  }), [zonas, celdas, hora, alertas, ejemplo]);
  const actual = ubicadas.find(z => z.id === elegida) || null;
  const hayRiesgo = (celdas || []).some(c => c.hora === hora);

  useEffect(() => {
    if (sinWebgl || !caja.current) return;
    let escena;
    try {
      escena = crearObra3D(caja.current, { onElegir: id => elegir.current?.(id),
        movimientoReducido: window.matchMedia?.('(prefers-reduced-motion: reduce)').matches });
    } catch { setSinWebgl(true); return; }
    api.current = escena;
    escena.irACamara(camaraInicial.current, true);
    return () => { escena.dispose(); api.current = null; };
  }, [sinWebgl]);
  useEffect(() => { api.current?.setPersonas(consentimientos.personas); }, [consentimientos, sinWebgl]);
  useEffect(() => {
    api.current?.setPeligros(peligros);
    api.current?.setEtiquetasPeligro(etiquetasPeligro.current);
    api.current?.mostrarPeligros(verPeligros);
  }, [peligros, verPeligros, sinWebgl]);
  useEffect(() => {
    api.current?.setZonas(ubicadas.map(({ id, name, nivel, pos }) => ({ id, name, nivel, pos })));
    api.current?.setEtiquetas(etiquetas.current);
    if (enfocarAlIniciar.current && api.current && elegida && ubicadas.some(z => z.id === elegida)) {
      enfocarAlIniciar.current = false; setCamara(''); api.current.enfocar(elegida);
    }
  }, [ubicadas, sinWebgl]);
  useEffect(() => { api.current?.seleccionar(elegida || null); }, [elegida, ubicadas]);

  function irA(id) { setCamara(id); camaraInicial.current = id; api.current?.irACamara(id); }
  // Al elegir una zona la vista general se acerca a ella; una cámara fija no se mueve, solo marca la zona.
  function elegirZona(id) {
    onElegir(id);
    if (camaraActual?.fija) return;
    if (id) { setCamara(''); api.current?.enfocar(id); } else irA(camara || 'general');
  }
  const camaraActual = camaras.find(c => c.id === camara);
  const fija = Boolean(camaraActual?.fija);
  // Flechas de la escena: recorren las cámaras en orden. Con una zona enfocada se parte desde la vista general.
  const posCamara = Math.max(0, camaras.findIndex(c => c.id === camara));
  const vecina = paso => camaras[(posCamara + paso + camaras.length) % camaras.length];
  useEffect(() => {
    if (!fija) return;
    const t = setInterval(() => setAhora(new Date()), 1000);
    return () => clearInterval(t);
  }, [fija]);
  const fuente = ejemplo ? 'Riesgo: datos de ejemplo, no la obra en vivo'
    : hayRiesgo ? `Riesgo estimado por el motor Monte Carlo · ${hora}:00` : `Sin estimación del motor para las ${hora}:00`;

  return <div className="obra3d">
    <div className="obra3dbarra">
      <div className="obra3dcamaras" role="group" aria-label="Cámaras virtuales de la escena">
        {camaras.map(c => <button key={c.id} type="button" aria-pressed={camara === c.id} onClick={() => irA(c.id)}>
          {c.fija ? <Video size={15} aria-hidden="true"/> : <Box size={15} aria-hidden="true"/>}{c.etiqueta}</button>)}
      </div>
      <div className="obra3dacciones">
      <button type="button" className="obra3dverpeligros" aria-pressed={verPeligros} onClick={() => setVerPeligros(v => !v)}>
        <TriangleAlert size={15} aria-hidden="true"/>Factores de riesgo<small>{activos} activo{activos === 1 ? '' : 's'}</small></button>
      {onVideos && <button type="button" className="obra3dverpeligros obra3dvideos" onClick={onVideos}><Film size={15} aria-hidden="true"/>Videos de obra<small>video real</small></button>}
      <button type="button" className="obra3dvivo" onClick={onLive}><span className="obra3dpunto" aria-hidden="true"/><Radio size={17} aria-hidden="true"/>Abrir En vivo<small>cámara real</small></button>
      </div>
    </div>

    <div className="obra3descenario">
      <div className={'obra3dlienzo' + (fija && !sinWebgl ? ' fija' : '')}>
        {sinWebgl ? <Estado tono="error" titulo="Este navegador no puede mostrar la vista 3D">Usa el plano (pantalla anterior) o la lista de zonas de al lado: tienen los mismos datos.</Estado>
          : <div ref={caja} className="obra3dcanvasbox" role="img" aria-label={'Representación 3D simulada de la obra. ' + (camaraActual?.descripcion || '') + ` Censura simulada: ${censura.censuradas} personas censuradas y ${censura.visibles} visibles con consentimiento vigente.`}/>}
        {fija && !sinWebgl && <div className="obra3dcctv" aria-hidden="true"/>}
        {!sinWebgl && [[-1, 'anterior', ChevronLeft], [1, 'siguiente', ChevronRight]].map(([paso, nombre, Flecha]) =>
          <button key={nombre} type="button" className={'obra3dflecha ' + nombre} onClick={() => irA(vecina(paso).id)}
            aria-label={'Cámara ' + nombre + ': ' + vecina(paso).etiqueta} title={vecina(paso).etiqueta}><Flecha size={34} strokeWidth={1.5} aria-hidden="true"/></button>)}
        <span className="obra3dsimulada"><Box size={14} aria-hidden="true"/>Representación 3D simulada</span>
        {fija && !sinWebgl && <span className="obra3dhud" aria-hidden="true"><i/>REC · {camaraActual.etiqueta}<time>{relojCamara(ahora)}</time></span>}
        <span className={'obra3dfuente' + (ejemplo ? ' ejemplo' : hayRiesgo ? '' : ' vacia')} role="status">{fuente}</span>
        {!sinWebgl && <div className="obra3detiquetas">{ubicadas.map(z => <button key={z.id} type="button" ref={el => el ? etiquetas.current.set(z.id, el) : etiquetas.current.delete(z.id)}
          className={'obra3detiqueta nivel3d-' + (z.nivel || 'sin')} aria-pressed={z.id === elegida} onClick={() => elegirZona(z.id)}
          aria-label={`${z.name}: ${z.nivel ? 'riesgo ' + z.nivel : 'sin medición'}${z.alertasZona.length ? ', ' + z.alertasZona.length + ' alertas' : ''}`}>
          <b>{z.id}</b><span>{z.nivel ? 'Riesgo ' + z.nivel : 'Sin medición'}</span>
          {z.alertasZona.length > 0 && <em><TriangleAlert size={12} aria-hidden="true"/>{z.alertasZona.length}</em>}</button>)}
          {verPeligros && peligros.map(p => <button key={p.id} type="button" ref={el => el ? etiquetasPeligro.current.set(p.id, el) : etiquetasPeligro.current.delete(p.id)}
            className={'obra3dpeligro' + (p.activo ? ' activo' : '')} onClick={() => elegirZona(p.zona)}
            aria-label={`${p.nombre}, zona ${p.zona}: ${p.activo ? 'factor activo según el motor, ' + pct(p.aporte) + ' del riesgo' : 'sin aporte del motor a esta hora'}`}>
            <TriangleAlert size={12} aria-hidden="true"/><span>{p.nombre}</span></button>)}</div>}
        {!sinWebgl && <p className="obra3dayuda" aria-hidden="true">{fija ? 'Cámara fija · toca una zona para ver su detalle' : 'Arrastra para girar · rueda o pellizco para acercar · toca una zona'}</p>}
      </div>
      <div className="obra3dleyenda" role="note" aria-label="Qué se censura en la escena">
        <strong><EyeOff size={15} aria-hidden="true"/>Censura simulada en la escena</strong>
        <ul>
          <li><i className="pix" aria-hidden="true"/><span>Peatones, gente ajena a la obra: <b>siempre censurados</b> ({censura.peatones})</span></li>
          <li><i className="pix" aria-hidden="true"/><span>Trabajadores sin consentimiento vigente{censura.sinRegistro > 0 ? ' o sin registro' : ''}: <b>censurados</b> ({censura.sinConsentimiento + censura.sinRegistro})</span></li>
          <li><i className="ok" aria-hidden="true"/><span>Trabajadores con consentimiento de monitoreo vigente: <b>visibles</b> ({censura.visibles})</span></li>
        </ul>
        <p className={consentimientos.origen === 'simulado' ? 'simulado' : ''}>{consentimientos.origen === 'backend'
          ? `Consentimiento real de la empresa: ${reales.length} ${reales.length === 1 ? 'trabajador registrado' : 'trabajadores registrados'}, ${vigentes} con consentimiento vigente. Las figuras sin un registro detrás se censuran.`
          : 'Consentimiento simulado: esta empresa aún no tiene trabajadores registrados (o no hay conexión), así que se usa un dato de ejemplo.'}
          {' '}Es la misma regla que el video real: ante la duda, se censura.</p>
      </div>
      <p className="obra3dcamaratexto">{camaraActual ? <><strong>{camaraActual.etiqueta}:</strong> {camaraActual.descripcion}</> : actual && <><strong>Zona {actual.id} enfocada.</strong></>} Máquinas, personas y edificio son simulados; la posición de cada zona es ilustrativa, no el plano real.</p>
    </div>

    <div className="obra3dpanel" role="region" aria-label="Detalle de la zona" aria-live="polite">
      {!ubicadas.length ? <Estado titulo="Todavía no hay zonas">Aparecerán cuando se cargue el plan de la obra. Mientras tanto la escena muestra solo la obra simulada.</Estado>
        : !actual ? <>
          <h3>Elige una zona</h3>
          <p className="obra3dnota">Toca un recuadro o una etiqueta en la escena, o elige aquí.</p>
          <ul className="obra3dlista">{ubicadas.map(z => <li key={z.id}><button type="button" onClick={() => elegirZona(z.id)}>
            <span><b>{z.id}</b> {z.name}</span><Nivel indice={z.celda?.indice} corto/>{z.alertasZona.length > 0 && <em>{z.alertasZona.length} alerta{z.alertasZona.length === 1 ? '' : 's'}</em>}</button></li>)}</ul>
          <h4>Peligros marcados en la escena · {hora}:00</h4>
          <p className="obra3dnota">Franjas amarillas y negras: el motor dice que ese factor aporta riesgo en su zona a esta hora. Tenues: está en la escena, pero hoy no suma. El lugar es ilustrativo.</p>
          <ul className="obra3dpeligros">{[...peligros].sort((a, b) => b.aporte - a.aporte).map(p => <li key={p.id} className={p.activo ? 'activo' : ''}><button type="button" onClick={() => elegirZona(p.zona)}>
            <i aria-hidden="true"/><span><b>{p.nombre}</b><small>{p.zona} · {factores[p.factor]?.[0] || p.factor}</small></span>
            <em>{p.activo ? pct(p.aporte) : p.sinMedicion ? 'Sin medición' : 'Sin aporte'}</em></button></li>)}</ul>
        </> : <>
          <div className="obra3dtitulo"><div><small>{actual.id}</small><h3>{actual.name}</h3></div><button type="button" className="obra3dcerrar" onClick={() => elegirZona('')} aria-label="Volver a la lista de zonas">×</button></div>
          <Nivel indice={actual.celda?.indice}/>
          {actual.celda ? <dl className="obra3ddatos">
            <div><dt>Índice de riesgo · {hora}:00</dt><dd>{numero(actual.celda.indice, { maximumFractionDigits: 2 })}</dd></div>
            <div><dt>Probabilidad de incidente</dt><dd>{prob(actual.celda.prob)}{Array.isArray(actual.celda.ic95) && <small>IC 95 %: {prob(actual.celda.ic95[0])} a {prob(actual.celda.ic95[1])}</small>}</dd></div>
            {Number.isFinite(actual.celda.prob_caida) && <div><dt>Caída</dt><dd>{prob(actual.celda.prob_caida)}</dd></div>}
            {Number.isFinite(actual.celda.prob_golpe) && <div><dt>Golpe</dt><dd>{prob(actual.celda.prob_golpe)}</dd></div>}
            {Number.isFinite(actual.celda.personas) && <div><dt>Personas en el plan</dt><dd>{actual.celda.personas}</dd></div>}
          </dl> : <p className="obra3dnota">El motor no tiene una estimación de esta zona para las {hora}:00.</p>}
          <h4>Factores de riesgo · {hora}:00</h4>
          {factoresDe(actual.celda).length ? <ul className="obra3dfactores">{factoresDe(actual.celda).map(f => {
            const lugares = peligrosDeZona(peligros, actual.id).filter(p => p.factor === f.clave);
            return <li key={f.clave}><div><b>{f.nombre}</b><span>{pct(f.valor)} del riesgo</span></div>
              <i aria-hidden="true"><s style={{ width: Math.min(100, f.valor * 100) + '%' }}/></i>
              <small>{lugares.length ? 'En la escena: ' + lugares.map(p => p.nombre).join(', ') : 'Sin un lugar dibujado en la escena'} · {f.consejo}</small></li>;
          })}</ul> : <p className="obra3dnota">{actual.celda ? 'El motor no informa factores que sumen riesgo en esta zona a esta hora.' : 'Sin estimación del motor para esta hora.'}</p>}
          {peligrosDeZona(peligros, actual.id).some(p => !p.activo) && <p className="obra3dnota"><small>También marcados en la escena, sin aporte a esta hora: {peligrosDeZona(peligros, actual.id).filter(p => !p.activo).map(p => p.nombre).join(', ')}.</small></p>}
          <h4>Observado desde arriba</h4>
          {actual.observation ? <p className="obra3dnota">{Number.isFinite(actual.observation.personas) ? actual.observation.personas + (actual.observation.personas === 1 ? ' persona' : ' personas') : 'Personas sin dato'}
            {Object.keys(actual.observation.maquinaria || {}).length > 0 && ' · ' + Object.entries(actual.observation.maquinaria).map(([k, v]) => areaHazardName(k) + ' (' + v + ')').join(', ')}
            {actual.observation.peligros?.length > 0 && ' · Peligros: ' + actual.observation.peligros.map(areaHazardName).join(', ')}
            {actual.ts && <small> · {observacionEjemplo ? 'dato de ejemplo' : 'vista el ' + fechaHora(actual.ts)}</small>}</p>
            : <p className="obra3dnota">La cámara superior todavía no informa esta zona.</p>}
          <h4>Alertas de la zona</h4>
          {ejemplo ? <p className="obra3dnota">Con datos de ejemplo no se muestran alertas reales.</p>
            : actual.alertasZona.length ? <ul className="obra3dalertas">{actual.alertasZona.slice(0, 3).map(a => <li key={a.id} className={'sev-' + (a.severidad || 'sin')}>
              <span>{a.mensaje || a.codigo || 'Alerta sin detalle'}</span><small>{[a.severidad && 'Severidad ' + a.severidad, horaDe(a.ts)].filter(Boolean).join(' · ')}</small></li>)}
              {actual.alertasZona.length > 3 && <li className="obra3dmas">y {actual.alertasZona.length - 3} más en En vivo</li>}</ul>
            : <p className="obra3dnota">Sin alertas registradas en esta zona.</p>}
          <button type="button" className="secondary obra3ddetalle" onClick={() => onDetalle(actual.id)}>Ver por qué tiene ese riesgo<ChevronRight size={16} aria-hidden="true"/></button>
        </>}
    </div>
  </div>;
}
