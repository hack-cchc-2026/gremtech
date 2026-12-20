import React, { useEffect, useState } from 'react';
import { empresaRecordada, recordarEmpresa, setEmpresaActual, validEmpresas } from './empresaScope.js';
import './empresa-selector.css';

export function EmpresaSelector({ empresas, empresa, onChange }) {
  if (!empresas?.length) return null;
  return <label className="empresaselector">Empresa activa
    <select value={empresa || ''} onChange={e => onChange(e.target.value)}>
      {!empresa && <option value="" disabled>Selecciona una empresa</option>}
      {empresas.map(e => <option key={e.id} value={e.id}>{e.nombre}</option>)}
    </select>
  </label>;
}

export default function EmpresaGate({ children }) {
  const [state, setState] = useState({ status: 'loading', empresas: [] });
  const [empresa, setEmpresa] = useState(null);
  const [attempt, retry] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setState({ status: 'loading', empresas: [] });
    async function load() {
      try {
        const response = await fetch('/api/empresas', { signal: controller.signal, cache: 'no-store' });
        if (response.status === 404) {
          setState({ status: 'legacy', empresas: [] }); return;
        }
        if (!response.ok) throw new Error('No se pudieron consultar las empresas (' + response.status + ').');
        const empresas = validEmpresas(await response.json());
        if (!empresas.length) throw new Error('No hay empresas disponibles para esta sesión.');
        const inicial = empresas.length === 1 ? empresas[0].id : empresaRecordada(empresas);
        if (inicial) { setEmpresaActual(inicial); setEmpresa(inicial); }
        setState({ status: 'ready', empresas });
      } catch (error) {
        if (!controller.signal.aborted) setState({ status: 'error', error: error.message, empresas: [] });
      }
    }
    load();
    return () => controller.abort();
  }, [attempt]);
  function change(id) {
    if (!state.empresas.some(e => e.id === id)) return;
    setEmpresaActual(id);
    setEmpresa(id);
    recordarEmpresa(id);
  }
  const marca = <p className="empresamarca"><img src="/helmet.svg" alt=""/> gremtech</p>;
  if (state.status === 'loading') return <div className="empresagate" role="status">{marca}<h1>Preparando tu obra</h1><p>Estamos consultando las empresas disponibles.</p></div>;
  if (state.status === 'error') {
    const sinEmpresas = state.error === 'No hay empresas disponibles para esta sesión.';
    return <div className="empresagate" role="alert">{marca}
      <h1>{sinEmpresas ? 'No tienes empresas disponibles' : 'No pudimos conectar con la obra'}</h1>
      <p>{sinEmpresas ? 'Pide a la persona que administra Gremtech que te asigne una empresa.'
        : 'El sistema de la obra no respondió como esperábamos. Revisa que esté encendido y que tengas conexión. Luego pulsa «Reintentar».'}</p>
      <button type="button" className="botonprincipal" onClick={() => retry(n => n + 1)}>Reintentar</button>
      <details><summary>Detalle técnico</summary><code>{state.error}</code></details></div>;
  }
  if (state.status === 'ready' && !empresa) return <div className="empresagate">{marca}
    <h1>¿Qué empresa quieres revisar?</h1><p>Verás solo la obra, las alertas y los trabajadores de la empresa que elijas. Podrás cambiarla más adelante.</p>
    <EmpresaSelector empresas={state.empresas} empresa={empresa} onChange={change}/>
  </div>;
  return children({ empresa, empresas: state.empresas, onChangeEmpresa: change, legacy: state.status === 'legacy' });
}
