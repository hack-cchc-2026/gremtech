import React, { useEffect, useState } from 'react';
import { HardHat } from 'lucide-react';
import example from '../../docs/ejemplos/observacion_epp.json';
import criteriosIncluidos from '../../docs/ejemplos/epp_por_rol.json';
import { eppRows } from './eppData.js';
import { Estado } from './Guia';
import { UnoPorUno } from './Slides';
import './panel-epp.css';
import { originLabel } from './dataOrigin.js';

const labels = { casco: 'Casco', chaleco: 'Chaleco', guantes: 'Guantes', lentes: 'Lentes', calzado: 'Calzado' };
const states = { detected: 'Detectado', missing: 'Parece faltar', unknown: 'No se alcanza a ver' };
const roles = { constructor: 'Constructor', soldador: 'Soldador', operador_maquinaria: 'Operador de maquinaria',
  ingeniero: 'Ingeniero', prevencionista: 'Prevencionista', supervisor: 'Supervisor' };

export default function PanelEpp({ observation, receivedAt, connected, criterios }) {
  const criteria = criterios || criteriosIncluidos;
  const [source, setSource] = useState('received');
  const [now, setNow] = useState(Date.now);
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 5000); return () => clearInterval(timer); }, []);
  const data = source === 'example' ? example : observation;
  const people = Array.isArray(data?.personas) ? data.personas : [];
  const fresh = connected && receivedAt && now - receivedAt < 15000;
  return <div className="epppanel">
    <div className="epphead">
    <p className="datasourcelabel" role="status">{source === 'example' || data?.es_ejemplo === true ? 'Estás viendo datos de ejemplo'
      : !data ? 'Sin observaciones recibidas' : (fresh ? 'Datos en vivo' : 'Última observación recibida, puede no estar al día') + ' · ' + originLabel(data.es_ejemplo)}
      {data?.zona && <> · Zona {data.zona}</>}{data?.ts && <> · {data.ts.replace('T', ' ').slice(0, 16)}</>}</p>
      <label className="campohora">Datos<select value={source} onChange={e => setSource(e.target.value)}>
        <option value="received">De la cámara</option><option value="example">De ejemplo</option>
      </select></label></div>
    {!people.length ? <Estado icon={HardHat} titulo="Aún no hay personas observadas">Cuando la cámara detecte a alguien, lo verás aquí.</Estado> :
      <UnoPorUno nombre="Persona" items={people.map((person, index) => ({ id: person.track ?? index, person }))}>{({ person }) => <article className="eppcard">
        <h3>{roles[person.rol] || 'Rol sin identificar'}</h3>
        {!person.rol && <p>Se muestran los requisitos básicos.</p>}
        <ul>{eppRows(person, criteria).map(row => <li key={row.key}>
          <span>{labels[row.key]}{row.required && <small>Requerido</small>}</span>
          <span className={'eppstate ' + row.state}>{states[row.state]}</span>
        </li>)}</ul>
      </article>}</UnoPorUno>}
    <p className="epphint">Confirma siempre en terreno. Los requisitos por rol {criterios ? 'vienen del sistema de la obra y' : 'son los de referencia de la app y'} aún deben validarse.</p>
  </div>;
}
