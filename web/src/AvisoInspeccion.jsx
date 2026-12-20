import React, { useEffect, useState } from 'react';
import { Check, CheckCheck, CircleMinus, ListChecks } from 'lucide-react';
import { api } from './backend';
import './aviso-inspeccion.css';

const acuses = [
  { estado: 'recibida', label: 'Recibida', ayuda: 'Leí la instrucción', icon: Check },
  { estado: 'cumplida', label: 'Cumplida', ayuda: 'Ya hice lo que pide', icon: CheckCheck },
  { estado: 'no_aplica', label: 'No aplica', ayuda: 'No corresponde', icon: CircleMinus }
];

// Aviso de inspección pedida por el agente de área. Se responde aquí mismo (antes se hacía en la vista del portador).
// `run(accion, textoExito)` es el mismo ayudante de main.jsx: muestra el aviso de éxito o de error.
export default function AvisoInspeccion({ instruccion, run, extra }) {
  const [abierto, setAbierto] = useState(false);
  const [enviado, setEnviado] = useState('');
  useEffect(() => { setAbierto(false); setEnviado(''); }, [instruccion?.id]);
  if (instruccion?.accion !== 'inspeccionar') return null;
  const responder = estado => run(async () => {
    await api('/instrucciones/' + instruccion.id + '/acuse', { method: 'POST', body: JSON.stringify({ estado }) });
    setEnviado(estado); setAbierto(false);
  }, 'Tu respuesta fue enviada: ' + acuses.find(a => a.estado === estado).label.toLowerCase() + '.');
  return <aside className="areainspection avisoinspeccion" role="status"><ListChecks size={24} aria-hidden="true"/>
    <div><strong>Te piden inspeccionar la zona {instruccion.zona}</strong><p>{instruccion.motivo || instruccion.mensaje_voz || 'Revisar la zona en terreno.'}</p>
      {enviado && <p className="avisorespondido">Respondiste: <b>{acuses.find(a => a.estado === enviado).label}</b></p>}</div>
    {extra}
    {!abierto ? <button type="button" onClick={() => setAbierto(true)} disabled={!instruccion.id}>{enviado ? 'Cambiar respuesta' : 'Responder'}</button>
      : <div className="avisoacuses" role="group" aria-label="Responder la instrucción">{acuses.map(({ estado, label, ayuda, icon: Icon }) =>
        <button type="button" key={estado} aria-pressed={enviado === estado} title={ayuda} onClick={() => responder(estado)}>
          <Icon size={18} aria-hidden="true"/>{label}</button>)}
        <button type="button" className="avisocancelar" onClick={() => setAbierto(false)} aria-label="Cancelar">×</button></div>}
  </aside>;
}
