import React, { useEffect, useState } from 'react';
import { HardHat } from 'lucide-react';
import example from '../../docs/ejemplos/observacion_epp.json';
import criteria from '../../docs/ejemplos/epp_por_rol.json';
import { eppRows } from './eppData.js';
import './panel-epp.css';
import { originLabel } from './dataOrigin.js';

const labels = { casco: 'Casco', chaleco: 'Chaleco', guantes: 'Guantes', lentes: 'Lentes', calzado: 'Calzado' };
const states = { detected: 'Detectado', missing: 'Falta según visión', unknown: 'No visible / sin dato' };
const roles = { constructor: 'Constructor', soldador: 'Soldador', operador_maquinaria: 'Operador de maquinaria',
  ingeniero: 'Ingeniero', prevencionista: 'Prevencionista', supervisor: 'Supervisor' };

export default function PanelEpp({ observation, receivedAt, connected }) {
  const [source, setSource] = useState('received');
  const [now, setNow] = useState(Date.now);
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 5000); return () => clearInterval(timer); }, []);
  const data = source === 'example' ? example : observation;
  const people = Array.isArray(data?.personas) ? data.personas : [];
  const fresh = connected && receivedAt && now - receivedAt < 15000;
  return <section className="epppanel" aria-labelledby="epp-title">
    <div className="epphead"><div><h2 id="epp-title"><HardHat size={20} aria-hidden="true"/> EPP por persona</h2>
      <p>Elementos de protección observados y requisitos por rol según el criterio del equipo.</p></div>
      <label>Fuente<select value={source} onChange={e => setSource(e.target.value)}>
        <option value="received">Observaciones del backend</option><option value="example">Ejemplo del contrato</option>
      </select></label>
    </div>
    <p className="datasourcelabel" role="status">{source === 'example' || data?.es_ejemplo === true ? 'Datos de ejemplo'
      : !data ? 'Sin observaciones recibidas' : (fresh ? 'Observación recibida por WebSocket' : 'Última observación recibida · puede estar desactualizada') + ' · ' + originLabel(data.es_ejemplo)}
      {data?.zona && <> · {data.zona}</>}{data?.ts && <> · {data.ts}</>}</p>
    {!people.length ? <p>No hay personas informadas en esta observación.</p> :
      <div className="eppgrid">{people.map((person, index) => <article key={person.track ?? index} className="eppcard">
        <h3>Persona {index + 1} · {roles[person.rol] || 'Rol sin identificar'}</h3>
        {!person.rol && <p>Se muestran los requisitos base del criterio del equipo.</p>}
        <ul>{eppRows(person, criteria).map(row => <li key={row.key}>
          <span>{labels[row.key]}{row.required && <small>Requerido</small>}</span>
          <span className={'eppstate ' + row.state}>{states[row.state]}</span>
        </li>)}</ul>
      </article>)}</div>}
    <p className="epphint">Una prenda no visible queda sin confirmar. Los requisitos por rol son un criterio del equipo pendiente de validación con el mentor.</p>
  </section>;
}
