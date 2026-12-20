import React, { useEffect, useRef, useState } from 'react';

// Casco de la marca. El nombre sale desde detrás del casco al pasar el ratón, tocarlo o enfocarlo, y el ojo parpadea.
// `intro`: al aparecer muestra el nombre y luego lo guarda. `onClick`: en pantallas táctiles, el primer toque solo despliega.
export function Marca({ intro = false, inversa = false, detalle, etiqueta, onClick }) {
  const [abierta, setAbierta] = useState(intro);
  const [parpadeos, setParpadeos] = useState(0);
  const reloj = useRef(null);
  const tactil = useRef(false);
  function mostrar(valor, despues) {
    clearTimeout(reloj.current);
    if (valor !== abierta) { setAbierta(valor); setParpadeos(n => n + 1); }
    if (despues) reloj.current = setTimeout(() => { setAbierta(false); setParpadeos(n => n + 1); }, despues);
  }
  useEffect(() => {
    if (intro) mostrar(true, 1900);
    return () => clearTimeout(reloj.current);
  }, []);
  function pulsar() {
    if (onClick && !(tactil.current && !abierta)) return onClick();
    mostrar(true, tactil.current ? 2800 : undefined);
  }
  return <button type="button" className={'marca' + (abierta ? ' abierta' : '') + (inversa ? ' inversa' : '')} aria-label={etiqueta}
    onPointerDown={e => { tactil.current = e.pointerType !== 'mouse'; }} onKeyDown={() => { tactil.current = false; }}
    onPointerEnter={e => { if (e.pointerType === 'mouse') mostrar(true); }}
    onPointerLeave={e => { if (e.pointerType === 'mouse') mostrar(false); }}
    onFocus={e => { if (e.currentTarget.matches(':focus-visible')) mostrar(true); }} onBlur={() => mostrar(false)} onClick={pulsar}>
    <svg className="marcacasco" viewBox="2 11 60 45" aria-hidden="true">
      <path d="M8 50V38.5a24 24 0 0 1 48 0V50Z" fill="#062d41"/>
      <path d="M26.5 13h11v8.5a1.5 1.5 0 0 1-1.5 1.5h-8a1.5 1.5 0 0 1-1.5-1.5Z" fill="#f0b90b"/>
      <path d="M23.5 16A24 24 0 0 0 8 38.5V46h48v-7.5A24 24 0 0 0 40.5 16v6a4 4 0 0 1-4 4h-9a4 4 0 0 1-4-4Z" fill="#f0b90b"/>
      <rect x="3" y="49" width="58" height="5.5" rx="1.5" fill="#f0b90b"/>
      <g key={parpadeos} className={'marcaojo' + (parpadeos ? ' parpadea' : '')}>
        <path d="M18 36.5C22 31.5 27 29.5 32 29.5s10 2 14 7c-4 4.5-9 6.5-14 6.5s-10-2-14-6.5Z" fill="#fff"/>
        <circle cx="32" cy="36" r="5.8" fill="#062d41"/><circle cx="34" cy="34" r="1.7" fill="#fff"/></g>
    </svg>
    <span className="marcaclip" aria-hidden="true"><span className="marcanombre"><strong>gremtech</strong>{detalle && <small>{detalle}</small>}</span></span>
  </button>;
}
