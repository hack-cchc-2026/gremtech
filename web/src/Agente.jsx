import React, { useEffect, useRef, useState } from 'react';
import { frasesAgente } from './secciones';

const DURACION = 5000;

// Agente siempre visible. Explica cada sección en una burbuja que se guarda sola; al pulsarlo se abre Agentes.
export default function Agente({ page, destino, go }) {
  const [abierta, setAbierta] = useState(false);
  const reloj = useRef(null);
  const guardarEn = ms => { clearTimeout(reloj.current); reloj.current = setTimeout(() => setAbierta(false), ms); };
  useEffect(() => {
    setAbierta(true); guardarEn(DURACION);
    return () => clearTimeout(reloj.current);
  }, [destino]);
  const texto = frasesAgente[page + ':' + destino?.ancla] || frasesAgente[page];
  const mantener = () => { clearTimeout(reloj.current); setAbierta(true); };
  return <div className={'agente' + (abierta ? ' hablando' : '')}
    onPointerEnter={e => { if (e.pointerType === 'mouse') mantener(); }} onPointerLeave={e => { if (e.pointerType === 'mouse') guardarEn(700); }}>
    <div className="agenteburbuja" role="status" onClick={() => go('agents')}>{texto}</div>
    <button type="button" className="agenteboton" aria-label="Agente. Ir a la sección Agentes" onClick={() => go('agents')}
      onFocus={e => { if (e.currentTarget.matches(':focus-visible')) mantener(); }} onBlur={() => guardarEn(700)}>
      <svg viewBox="0 0 48 48" aria-hidden="true">
        <path d="M11 21a13 13 0 0 1 26 0Z" fill="#f0b90b"/><rect x="7" y="20.500" width="34" height="4" rx="2" fill="#f0b90b"/>
        <path d="M13 26h22v5a9 9 0 0 1-9 9h-4a9 9 0 0 1-9-9Z" fill="#fff"/><rect x="16.500" y="28.500" width="15" height="5" rx="2.500" fill="#062d41"/>
        <circle className="agenteojo" cx="21" cy="31" r="1.400" fill="#5fd0ea"/><circle className="agenteojo" cx="27" cy="31" r="1.400" fill="#5fd0ea"/>
        <path d="M38 27v5a8 8 0 0 1-8 8" fill="none" stroke="#5fd0ea" strokeWidth="2" strokeLinecap="round"/></svg>
    </button>
  </div>;
}
