import React, { Component, Suspense, lazy, useEffect, useRef, useState } from 'react';
import { X } from 'lucide-react';
import { originLabel } from './dataOrigin.js';
import { ESTADOS, OBJETOS, getEscena, getImpacto, nombrePeligros, patchEscena } from './escenas';
import { errorAmable, factores } from './mensajes.js';
import { InfoHelp } from './UiHelp';
import './simulacion-escena.css';

// El componente 3D es de otra pista (SimulacionPeligro.jsx). Si el archivo no está, se usa la foto con las cajas.
const cargadores = import.meta.glob('./SimulacionPeligro.jsx');
const Simulacion3D = cargadores['./SimulacionPeligro.jsx']
  ? lazy(() => cargadores['./SimulacionPeligro.jsx']().then(m => ({ default: m.default || m.SimulacionPeligro })))
  : null;

const numero = n => Number(n).toLocaleString('es-CL', { maximumFractionDigits: 2 });
const indice = n => Number(n).toLocaleString('es-CL', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

class Contenedor extends Component {
  state = { fallo: false };
  static getDerivedStateFromError() { return { fallo: true }; }
  render() { return this.state.fallo ? this.props.respaldo : this.props.children; }
}

function FotoConCajas({ escena, aviso }) {
  return <div>
    <div className="escenavista">
      <img alt={'Foto censurada de la zona ' + escena.zona + ' con ' + nombrePeligros(escena).toLowerCase() + ' marcada'}
        src={'data:image/jpeg;base64,' + escena.fondo_jpg}/>
      <svg viewBox={`0 0 ${escena.ancho} ${escena.alto}`} preserveAspectRatio="none" aria-hidden="true">
        {(escena.peligros || []).map((p, i) => p.caja && p.caja.length === 4 && <g key={i}>
          <rect x={p.caja[0]} y={p.caja[1]} width={p.caja[2] - p.caja[0]} height={p.caja[3] - p.caja[1]}
            fill="none" stroke="#ffb703" strokeWidth={Math.max(2, escena.ancho / 200)}/>
          <text x={p.caja[0] + 4} y={Math.max(14, p.caja[1] - 6)} fill="#ffb703" fontSize={Math.max(12, escena.ancho / 40)}>{OBJETOS[p.codigo] || p.codigo}</text>
        </g>)}
      </svg>
    </div>
    <p className="escenaaviso">{aviso}</p>
  </div>;
}

function errorImpacto(e) {
  const m = e.message || '';
  if (m.includes('502')) return 'El cálculo de riesgo no está disponible ahora. Puedes ver la simulación y volver a intentarlo más tarde.';
  if (m.includes('409')) return 'El peligro se registró fuera de la jornada (08:00 a 17:59), por lo que no hay un riesgo calculado para esa hora.';
  if (m.includes('404')) return 'Este registro ya no existe. Se borra después de 24 horas.';
  return 'No pudimos calcular el efecto en el riesgo. ' + errorAmable(m);
}

function Impacto({ impacto, error }) {
  if (error) return <div className="escenaimpacto"><h3>Efecto en el riesgo</h3><p className="escenaerror" role="alert">{error}</p></div>;
  if (!impacto) return <div className="escenaimpacto"><h3>Efecto en el riesgo</h3><p>Calculando…</p></div>;
  const hora = String(impacto.hora).padStart(2, '0') + ':00';
  return <div className="escenaimpacto">
    <h3>Riesgo de {impacto.zona} a las {hora}</h3>
    <p style={{ margin: 0, fontSize: 13 }}>Compara el índice de riesgo de la zona con y sin {impacto.peligros.map(c => (OBJETOS[c] || c).toLowerCase()).join(' y ')}.</p>
    <div className="escenacifras">
      <div><span>Con peligro</span><strong>{indice(impacto.con.indice)}</strong></div>
      <div><span>Sin peligro</span><strong>{indice(impacto.sin.indice)}</strong></div>
      <div><span>Reducción</span><strong>{numero(impacto.reduccion_pct)} %</strong></div>
    </div>
    <p style={{ margin: '6px 0 0', fontSize: 14 }}>{impacto.lectura}</p>
    {impacto.factores_criterio.map(f => <p key={f.codigo} className="escenacriterio">
      {OBJETOS[f.codigo] || f.codigo} cuenta como «{factores[f.factor]?.[0] || f.factor}» (×{numero(f.multiplicador)}):{' '}
      <b>{f.tipo === 'criterio' ? 'criterio, sin fuente' : f.fuente}</b>.
      {f.tipo === 'criterio' && ' Falta validarlo con el mentor sectorial.'}
    </p>)}
    <p className="escenapie">Es riesgo relativo según el motor, no la probabilidad de un accidente. Con {numero(impacto.n_sim)} simulaciones, semilla {impacto.semilla}.</p>
  </div>;
}

// Ventana de una escena: foto o simulación, cifras del motor y estado (despejada / falso positivo).
export function VerSimulacion({ escenaId, onClose, onEstado }) {
  const [escena, setEscena] = useState(null);
  const [errorEscena, setErrorEscena] = useState('');
  const [impacto, setImpacto] = useState(null);
  const [errorImpacto_, setErrorImpacto] = useState('');
  const [motivo, setMotivo] = useState('');
  const [pidiendoMotivo, setPidiendoMotivo] = useState(false);
  const [ocupado, setOcupado] = useState(false);
  const [errorEstado, setErrorEstado] = useState('');
  const cerrar = useRef(null);

  useEffect(() => {
    let disposed = false;
    setEscena(null); setImpacto(null); setErrorEscena(''); setErrorImpacto('');
    getEscena(escenaId).then(e => { if (!disposed) setEscena(e); })
      .catch(e => { if (!disposed) setErrorEscena(e.message.includes('404') ? 'Este registro ya no existe. Se borra después de 24 horas.' : 'No pudimos cargar la simulación. ' + errorAmable(e.message)); });
    getImpacto(escenaId).then(i => { if (!disposed) setImpacto(i); })
      .catch(e => { if (!disposed) setErrorImpacto(errorImpacto(e)); });
    return () => { disposed = true; };
  }, [escenaId]);

  useEffect(() => {
    cerrar.current?.focus();
    const tecla = e => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', tecla);
    return () => window.removeEventListener('keydown', tecla);
  }, [onClose]);

  async function cambiar(estado, texto) {
    setOcupado(true); setErrorEstado('');
    try {
      const nueva = await patchEscena(escenaId, estado, texto);
      setEscena(old => ({ ...old, estado: nueva.estado, motivo: nueva.motivo }));
      setPidiendoMotivo(false); setMotivo('');
      onEstado?.(estado, texto);
    } catch (e) { setErrorEstado('El cambio no se guardó. ' + errorAmable(e.message)); }
    finally { setOcupado(false); }
  }

  const aviso3d = 'La simulación 3D aún no está integrada en esta versión: se muestra la foto censurada con el peligro marcado.';
  return <div className="escenaoverlay" onMouseDown={e => { if (e.target === e.currentTarget) onClose(); }}>
    <div className="escenadialog" role="dialog" aria-modal="true" aria-labelledby="escena-titulo">
      <div className="escenahead">
        <div>
          <h2 id="escena-titulo">{escena ? nombrePeligros(escena) + ' en zona de paso · ' + escena.zona : 'Simulación del peligro'}</h2>
          {escena && <small>{escena.id} · {escena.ts?.replace('T', ' ').slice(0, 16)} · {ESTADOS[escena.estado] || escena.estado}
            <span className="escenaetiqueta ejemplo">{originLabel(escena.es_ejemplo)}</span>
            {escena.ilustrativa && <span className="escenaetiqueta ejemplo">Ilustrativa</span>}</small>}
        </div>
        <button ref={cerrar} type="button" onClick={onClose} aria-label="Cerrar"><X size={18} aria-hidden="true"/></button>
      </div>
      {errorEscena ? <p className="escenaerror" role="alert">{errorEscena}</p> : <div className="escenabody">
        <div>
          {!escena ? <p>Cargando escena…</p> : <Contenedor respaldo={<FotoConCajas escena={escena} aviso="No se pudo mostrar la simulación 3D; se muestra la foto censurada."/>}>
            {Simulacion3D
              ? <Suspense fallback={<p>Cargando simulación…</p>}><Simulacion3D escena={escena} onCerrar={onClose}/></Suspense>
              : <FotoConCajas escena={escena} aviso={aviso3d}/>}
          </Contenedor>}
          <p className="escenapie">{Simulacion3D
            ? 'Para qué sirve: ayuda a entender y explicar el peligro al equipo. Muestra un maniquí virtual sobre la foto censurada. Es una ilustración: no predice lesiones ni es una medición.'
            : 'Foto censurada con el peligro marcado. La simulación es ilustrativa: no predice lesiones ni es una medición.'}</p>
        </div>
        <div>
          <Impacto impacto={impacto} error={errorImpacto_}/>
          {escena && <h3 className="escenapregunta">¿Qué pasó con este peligro? <InfoHelp label="Estado del peligro">«Despejado»: ya se retiró. «Falso positivo»: no era un peligro y también se descarta su alerta. «Reabrir»: vuelve a quedar sin resolver.</InfoHelp></h3>}
          {escena && <div className="escenaacciones">
            <button type="button" disabled={ocupado || escena.estado === 'despejada'} onClick={() => cambiar('despejada')}>Despejado</button>
            <button type="button" disabled={ocupado || escena.estado === 'falso_positivo'} aria-expanded={pidiendoMotivo}
              onClick={() => setPidiendoMotivo(v => !v)}>Falso positivo</button>
            {escena.estado !== 'abierta' && <button type="button" disabled={ocupado} onClick={() => cambiar('abierta')}>Reabrir</button>}
          </div>}
          {pidiendoMotivo && <form onSubmit={e => { e.preventDefault(); if (motivo.trim()) cambiar('falso_positivo', motivo.trim()); }}>
            <label style={{ display: 'block', marginTop: 8, fontSize: 13 }}>Motivo
              <textarea required value={motivo} onChange={e => setMotivo(e.target.value)} style={{ display: 'block', width: '100%', minHeight: 60 }}/></label>
            <div className="escenaacciones"><button type="submit" disabled={ocupado || !motivo.trim()}>Confirmar falso positivo</button></div>
          </form>}
          {escena?.motivo && <p className="escenapie">Motivo: {escena.motivo}</p>}
          {errorEstado && <p className="escenaerror" role="alert">{errorEstado}</p>}
        </div>
      </div>}
    </div>
  </div>;
}
