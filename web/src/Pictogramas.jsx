import React from 'react';

// Pictogramas de línea para las pestañas de la cámara. Cada uno tiene su propia animación al pasar el mouse
// (camara-en-vivo.css): el letrero se sacude, el casco se balancea, el QR se escanea, el pare se agita, la campana suena.
const trazos = {
  zonas: <><path d="M12 22V11"/><g className="pg-mueve"><rect x="4" y="3" width="16" height="9" rx="1.5"/><path d="M9 5.5h6l-6 4h6"/></g><path d="M8.5 22h7"/></>,
  trabajadores: <g className="pg-mueve"><path d="M4 16h16"/><path d="M5.5 16a6.5 6.5 0 0 1 13 0"/><path d="M10 9.8V7.5h4v2.3"/><path d="M8 19.5h8"/></g>,
  qr: <><rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/>
    <path d="M14 14h3v3M21 14v0M17 21h4v-4M14 21v0"/><path className="pg-mueve pg-linea" d="M2 12h20"/></>,
  peligros: <g className="pg-mueve"><path d="M8.2 2.5h7.6l5.7 5.7v7.6l-5.7 5.7H8.2l-5.7-5.7V8.2Z"/><path d="M7 12h10"/></g>,
  alertas: <><g className="pg-mueve"><path d="M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15Z"/><path d="M12 3v2"/></g><path d="M10 21a2 2 0 0 0 4 0"/></>,
  epp: <g className="pg-mueve"><path d="M8 3 4 6v15h6v-7h4v7h6V6l-4-3-2 4h-4Z"/><path d="M4 12h6M14 12h6" className="pg-suave"/></g>
};

export function Pictograma({ nombre, size = 22 }) {
  return <svg className={'pictograma pg-' + nombre} viewBox="0 0 24 24" width={size} height={size} fill="none" stroke="currentColor"
    strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">{trazos[nombre]}</svg>;
}

// Dibujos de peligro con el mismo estilo de plano del mapa de riesgo.
const peligros = {
  escalera: <><path d="M20 44 30 6M40 44 50 6"/><path d="M28 14h18M26 22h18M24 30h18M22 38h18"/><path d="M4 44h56" className="suave"/></>,
  carga: <><path d="M6 6h52M32 6v12"/><path d="m26 18 6 4 6-4"/><rect x="20" y="22" width="24" height="12" rx="1"/><path d="M20 28h24" className="suave"/>
    <path d="M14 44h36M26 38v6M38 38v6" className="suave"/></>,
  zanja: <><path d="M2 18h18l6 22h12l6-22h18"/><path d="M30 30h4M28 35h8" className="suave"/><path d="M8 18v-6l4 3M50 18v-6l4 3" className="suave"/></>,
  maquinaria: <><rect x="6" y="26" width="30" height="10" rx="5"/><path d="M10 26V16h18v10M16 16V9h8l4 7"/><circle cx="12" cy="31" r="2"/><circle cx="30" cy="31" r="2"/>
    <path d="M28 18 46 6l10 14M52 20l6 2-2 8-8-2"/><path d="M2 42h60" className="suave"/></>,
  silla: <><path d="M20 6v26h22V6"/><path d="M20 20h22"/><path d="M20 32v12M42 32v12"/><path d="M4 44h56" className="suave"/></>,
  desorden: <><path d="M4 42h56" className="suave"/><path d="M8 42 22 30M14 42l18-16M30 40l22-6"/><rect x="38" y="16" width="14" height="10" rx="1" transform="rotate(12 45 21)"/><circle cx="16" cy="18" r="5"/></>,
  caida: <><path d="M4 18h24v26"/><path d="M28 44h32" className="suave"/><circle cx="40" cy="10" r="3"/><path d="M40 13v10l-6 6M40 23l6 6M34 17h12"/><path d="M52 24v10M56 28l-4 6-4-6" className="suave"/></>,
  peligro: <><path d="M32 6 58 42H6Z"/><path d="M32 18v12M32 35v1"/></>
};
const tipoPeligro = clave => /escal|andamio/.test(clave) ? 'escalera' : /carga|izaje|grua/.test(clave) ? 'carga' : /zanja|excav/.test(clave) ? 'zanja'
  : /maq|camion|retro|horquilla/.test(clave) ? 'maquinaria' : /silla/.test(clave) ? 'silla' : /desorden|material/.test(clave) ? 'desorden'
  : /caida|borde|altura/.test(clave) ? 'caida' : 'peligro';

export function DibujoPeligro({ clave }) {
  return <svg className="dibujopeligro" viewBox="0 0 64 48" aria-hidden="true">{peligros[tipoPeligro(clave || '')]}</svg>;
}
