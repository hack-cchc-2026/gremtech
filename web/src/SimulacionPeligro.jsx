import React, { useEffect, useRef, useState } from 'react';
import { DIRECCIONES, OPCIONES_INICIALES, crearSimulacion } from './sim3d';
import './simulacion-escena.css';

const coma = n => Number(n).toFixed(2).replace('.', ',');

/** Simulación 3D ilustrativa sobre la foto censurada de una escena (contrato v1.3). Un maniquí virtual
 *  pasa por el peligro detectado. No predice lesiones ni probabilidades; las cifras salen del motor. */
export default function SimulacionPeligro({ escena }) {
  const canvas = useRef(null);
  const motor = useRef(null);
  const [falla, setFalla] = useState(null);
  const [chip, setChip] = useState('');
  const [hud, setHud] = useState(null);
  const [diag, setDiag] = useState(null);
  const codigo = escena?.peligros?.[0]?.codigo;
  const [op, setOp] = useState({ ...OPCIONES_INICIALES, tipo: codigo === 'escalera' ? 'escalera' : 'silla' });

  useEffect(() => {
    let sim = null;
    try {
      sim = crearSimulacion(canvas.current, escena, op, { onChip: setChip, onHud: setHud, onDiag: setDiag, onError: setFalla });
    } catch (e) { setFalla(e); return undefined; }
    motor.current = sim;
    return () => { sim.destruir(); motor.current = null; };
    // La simulación se crea una vez por escena; los controles la cambian por `cambiar`.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [escena.id]);

  if (falla) throw falla; // la ventana lo recoge y muestra la foto con las cajas

  const cambiar = (clave, valor) => {
    setOp(o => ({ ...o, [clave]: valor }));
    motor.current?.cambiar(clave, valor);
  };
  const selector = (clave, etiqueta, opciones, num) => <label>{etiqueta}
    <select value={op[clave]} onChange={e => cambiar(clave, num ? Number(e.target.value) : e.target.value)}>
      {opciones.map(([v, t]) => <option key={v} value={v}>{t}</option>)}</select></label>;
  const rango = (clave, etiqueta, min, max, paso, texto) => <label>{etiqueta}
    <input type="range" min={min} max={max} step={paso} value={op[clave]} onChange={e => cambiar(clave, Number(e.target.value))}/>
    {texto && <span>{texto}</span>}</label>;

  return <div className="sim3d">
    <div className="sim3dcaja">
      <canvas ref={canvas} role="img" aria-label={'Simulación 3D ilustrativa del peligro en la zona ' + escena.zona}/>
      {chip && <div className="sim3dchip" role="status">{chip}</div>}
      {hud && <div className="sim3dhud" aria-hidden="true">Simulación física<br/>Fase: <b>{hud.fase}</b><br/>Tiempo: {hud.t} s<br/>Maniquí virtual</div>}
    </div>
    <div className="sim3dbarra">
      <button type="button" onClick={() => motor.current?.repetir()}>Repetir</button>
      {selector('dir', 'Llega de', Object.entries(DIRECCIONES).map(([v, t]) => [v, t]))}
      {selector('tipo', 'Peligro', [['silla', 'silla (modelo 3D)'], ['escalera', 'escalera (modelo 3D)'], ['marca', 'solo marcar lo detectado']])}
      {selector('vel', 'Velocidad', [[1, 'normal'], [0.5, 'lenta (0,5x)'], [0.25, 'muy lenta (0,25x)']], true)}
      {rango('ang', 'Girar vista', -12, 12, 1)}
      <details className="sim3dajustes"><summary>Ajustes avanzados</summary><div>
      {rango('cam', 'Altura de la cámara', 0.4, 2.5, 0.05, coma(op.cam) + ' m')}
      {rango('far', 'Escala de profundidad', 3, 14, 0.5)}
      <label className="sim3dcheck"><input type="checkbox" checked={op.malla} onChange={e => cambiar('malla', e.target.checked)}/> Ver malla</label>
      </div></details>
    </div>
    {diag && <p className="sim3ddiag">{diag.sinPeligro
      ? 'Sin objeto detectado en el suelo: haz clic en el suelo para poner el peligro.'
      : <>
        <b>Peligro:</b> {diag.objeto ? diag.objeto.clase + ' detectada (confianza ' + diag.objeto.confianza + ')' : 'punto marcado por ti'} · modelo simulado: {diag.modelo}.
        {' '}<b>Persona:</b> maniquí virtual que llega desde {DIRECCIONES[op.dir]} · el suelo es un plano que ajusta el {diag.suelo} % de los puntos.
        {' '}<span className="sim3dayuda">Calibra «Altura de la cámara» hasta que el modelo tenga el tamaño de la silla real (0,9 m de alto). Clic en el suelo para ponerlo en otro lado.</span></>}</p>}
  </div>;
}
