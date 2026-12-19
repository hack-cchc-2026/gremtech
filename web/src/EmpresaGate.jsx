import React, { useEffect, useState } from 'react';
import { setEmpresaActual, validEmpresas } from './empresaScope.js';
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
        if (empresas.length === 1) { setEmpresaActual(empresas[0].id); setEmpresa(empresas[0].id); }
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
  }
  if (state.status === 'loading') return <p className="empresagate" role="status">Consultando empresas…</p>;
  if (state.status === 'error') return <div className="empresagate" role="alert"><p>{state.error}</p>
    <button type="button" onClick={() => retry(n => n + 1)}>Reintentar</button></div>;
  if (state.status === 'ready' && !empresa) return <div className="empresagate">
    <h1>Selecciona la empresa</h1><p>Elige la empresa cuya obra quieres consultar.</p>
    <EmpresaSelector empresas={state.empresas} empresa={empresa} onChange={change}/>
  </div>;
  return children({ empresa, empresas: state.empresas, onChangeEmpresa: change, legacy: state.status === 'legacy' });
}
