import React, { useEffect, useState } from 'react';
import { ChevronDown, CircleCheck, CircleHelp, CircleX, Footprints, Glasses, Hand, HardHat } from 'lucide-react';
import example from '../../docs/ejemplos/observacion_epp.json';
import criteriosIncluidos from '../../docs/ejemplos/epp_por_rol.json';
import { filasPersonas, garments } from './eppData.js';
import { Estado } from './Guia';
import { Pictograma } from './Pictogramas';
import { SimboloRol, roleLabels } from './Roles';
import './panel-epp.css';

const nombres = { casco: 'Casco', chaleco: 'Chaleco', guantes: 'Guantes', lentes: 'Lentes', calzado: 'Calzado' };
const Chaleco = ({ size }) => <Pictograma nombre="epp" size={size}/>;
const iconos = { casco: HardHat, chaleco: Chaleco, guantes: Hand, lentes: Glasses, calzado: Footprints };
const estados = {
  detected: { texto: 'Detectado', Icono: CircleCheck },
  missing: { texto: 'Parece faltar', Icono: CircleX },
  unknown: { texto: 'No se alcanza a ver', Icono: CircleHelp }
};
const resumenEstado = { ok: 'Lleva lo requerido', revisar: 'Revisar en terreno', falta: 'Le falta algo' };

function Celda({ fila }) {
  const { texto, Icono } = estados[fila.state];
  return <td className={'eppcelda ' + fila.state + (fila.required ? ' requerido' : '')}>
    <span title={nombres[fila.key] + ': ' + texto + (fila.required ? ' (requerido)' : '')}><Icono size={20} aria-hidden="true"/>
      <span className="sr-only">{texto}{fila.required ? ', requerido' : ''}</span></span></td>;
}

// Elementos de protección: una tabla con una fila por persona y una columna por elemento.
// Al tocar una persona se despliega el detalle escrito de cada elemento.
export default function PanelEpp({ observation, receivedAt, connected, criterios, trabajadores = [] }) {
  const criteria = criterios || criteriosIncluidos;
  const [source, setSource] = useState('received');
  const [abierta, setAbierta] = useState(null);
  const [now, setNow] = useState(Date.now);
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 5000); return () => clearInterval(timer); }, []);
  const data = source === 'example' ? example : observation;
  const filas = filasPersonas(data?.personas, criteria, trabajadores);
  const fresh = connected && receivedAt && now - receivedAt < 15000;
  const ejemplo = source === 'example' || data?.es_ejemplo === true;
  const estadoDatos = ejemplo ? ['ejemplo', 'Ejemplo'] : !data ? ['sin', 'Sin datos'] : fresh ? ['vivo', 'En vivo'] : ['viejo', 'Último dato'];
  const conFalta = filas.filter(f => f.estado === 'falta').length;

  return <div className="epppanel">
    <div className="epphead">
      <p className="eppfuente" role="status"><span className={'eppfuente-punto ' + estadoDatos[0]} aria-hidden="true"/><b>{estadoDatos[1]}</b>
        {data?.zona && <span>Zona {data.zona}</span>}{data?.ts && <span>{data.ts.slice(11, 16)}</span>}</p>
      <div className="eppfuentes" role="group" aria-label="Datos">
        {[['received', 'Cámara'], ['example', 'Ejemplo']].map(([id, t]) => <button type="button" key={id} aria-pressed={source === id} onClick={() => { setSource(id); setAbierta(null); }}>{t}</button>)}
      </div>
    </div>

    {!filas.length ? <Estado icon={HardHat} titulo="Aún no hay personas observadas">Cuando la cámara detecte a alguien, lo verás aquí.</Estado> : <>
      <div className="eppresumen">
        <div><b>{filas.length}</b><span>persona{filas.length === 1 ? '' : 's'} a la vista</span></div>
        <div className={conFalta ? 'falta' : 'ok'}><b>{conFalta}</b><span>con algo faltante</span></div>
        <div className="ok"><b>{filas.filter(f => f.estado === 'ok').length}</b><span>con lo requerido</span></div>
      </div>
      <div className="epptablawrap"><table className="epptabla">
        <thead><tr><th scope="col" className="epppersona">Persona</th>{garments.map(g => { const I = iconos[g];
          return <th scope="col" key={g}><span className="eppth"><I size={20} aria-hidden="true"/><small>{nombres[g]}</small></span></th>; })}
          <th aria-hidden="true"/></tr></thead>
        <tbody>{filas.map(f => { const open = abierta === f.id; return <React.Fragment key={f.id}>
          <tr className={'eppfila ' + f.estado + (open ? ' abierta' : '')} onClick={() => setAbierta(open ? null : f.id)}>
            <th scope="row" className="epppersona"><button type="button" aria-expanded={open} onClick={e => { e.stopPropagation(); setAbierta(open ? null : f.id); }}>
              <SimboloRol rol={f.rol} size={16}/><span><strong>{f.alias || 'Persona ' + f.numero}</strong>
                <small>{f.rol ? roleLabels[f.rol] : f.trabajador ? 'Rol sin dato' : 'Sin QR'}</small></span></button></th>
            {f.rows.map(r => <Celda key={r.key} fila={r}/>)}
            <td className="eppflecha"><ChevronDown size={16} aria-hidden="true"/></td>
          </tr>
          {open && <tr className="eppdetalle"><td colSpan={garments.length + 2}>
            <p className={'eppveredicto ' + f.estado}>{resumenEstado[f.estado]}{!f.rol && ' · sin rol identificado, se usan los requisitos básicos'}</p>
            <ul>{f.rows.map(r => { const I = iconos[r.key], E = estados[r.state].Icono; return <li key={r.key}>
              <I size={18} aria-hidden="true"/><span>{nombres[r.key]}{r.required && <small>Requerido</small>}</span>
              <span className={'eppstate ' + r.state}><E size={14} aria-hidden="true"/> {estados[r.state].texto}</span></li>; })}</ul>
          </td></tr>}
        </React.Fragment>; })}</tbody>
      </table></div>
      <ul className="eppleyenda" aria-label="Cómo leer la tabla">
        <li className="detected"><CircleCheck size={15} aria-hidden="true"/> Detectado</li>
        <li className="missing"><CircleX size={15} aria-hidden="true"/> Parece faltar</li>
        <li className="unknown"><CircleHelp size={15} aria-hidden="true"/> No se ve</li>
        <li className="requerido"><i aria-hidden="true"/> Requerido para su rol</li>
      </ul>
    </>}
    <p className="epphint">«No se ve» no significa que falte. Confirma siempre en terreno{criterios ? '' : '; los requisitos son los de referencia de la app'}.</p>
  </div>;
}
