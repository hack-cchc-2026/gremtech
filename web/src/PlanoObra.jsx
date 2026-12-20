import React from 'react';
import { Nivel } from './Guia';
import { nivelRiesgo } from './mensajes.js';

// Dibujos de línea, como en un plano. Se eligen por el nombre de la zona; si no coincide, se usa una planta genérica.
const dibujos = {
  excavacion: <><path d="M4 62h62l10 22h40l10-22h30"/><path d="M82 74h8M96 78h8M106 72h6" className="suave"/>
    <rect x="12" y="50" width="38" height="12" rx="6"/><path d="M16 50V38h30v12M22 38V24h14l6 14M30 24v14"/><circle cx="18.5" cy="56" r="2"/><circle cx="43.500" cy="56" r="2"/>
    <g className="mueve"><path d="M46 42 70 18l22 22M46 47l25-22 17 18"/><path d="m86 42 10 1-1 12-12-2Z"/></g><path d="M130 62c4-10 8-14 13-14s9 5 12 14" className="suave"/></>,
  estructura: <><path d="M4 84h152"/><path d="M34 84V18M66 84V18M98 84V18M130 84V18"/><path d="M28 62h108M28 40h108M28 18h108M28 66h108M28 44h108M28 22h108"/>
    <path d="m34 62 32-18M66 62 34 44M98 40l32-18M130 40 98 22" className="suave"/><g className="mueve"><path d="M34 18V8M40 18V8M66 18V8M72 18V8M98 18V8M104 18V8M130 18V8M124 18V8"/></g></>,
  acopio: <><path d="M4 80h152"/><circle cx="20" cy="72" r="8"/><circle cx="36" cy="72" r="8"/><circle cx="52" cy="72" r="8"/><circle cx="28" cy="58" r="8"/><circle cx="44" cy="58" r="8"/><circle cx="36" cy="44" r="8"/>
    <path d="M112 70V44h16l8 14h10v12M118 44V30h14l6 28M108 70h42"/><circle cx="118" cy="73" r="7"/><circle cx="142" cy="73" r="6"/>
    <path d="M104 20v56"/><g className="mueve"><path d="M104 70H78M80 66V46h20v20ZM80 56h20"/></g></>,
  losa: <><path d="m10 46 62-28 78 22-62 32Z"/><path d="M10 46v8l78 26 62-32v-8M88 72v8"/><g className="suave mueve"><path d="m25 39 78 25M41 32l78 24M56 25l79 23M30 52l62-29M49 58l62-30M69 65l61-31"/></g>
    <path d="M24 59v22M88 80v8M136 56v22"/></>,
  planta: <><path d="M12 12h136v72H98M78 84H12V12M70 12v26M70 58v26M70 48h30M122 48h26"/><path d="M78 84a20 20 0 0 1 20-20v20M100 48a22 22 0 0 1 22-22v22" className="suave"/></>
};
const tipos = [['excavacion', /excav|fundaci|zanja/i], ['losa', /losa|techo|cubierta/i], ['acopio', /acopio|patio|bodega|maniobra|material/i], ['estructura', /estructura|piso|muro|moldaje|obra gruesa/i]];

export function DibujoZona({ nombre }) {
  const tipo = tipos.find(([, patron]) => patron.test(nombre || ''))?.[0] || 'planta';
  return <svg className="dibujozona" viewBox="0 0 160 96" aria-hidden="true">{dibujos[tipo]}</svg>;
}

// Esquema con estilo de plano. El contrato no trae coordenadas: el orden no representa la ubicación real y así se indica.
// `nota(id)`: texto opcional bajo el nivel (por ejemplo, lo que vio la cámara superior en la zona).
export default function PlanoObra({ zonas, celdas, hora, elegida, obra, onElegir, nota }) {
  return <div className="plano">
    <div className="planocota" aria-hidden="true"><i/><i/></div>
    <div className="planosalas">{zonas.map(z => {
      const indice = celdas.find(c => c.zona === z.id && c.hora === hora)?.indice;
      const texto = nota?.(z.id);
      return <button type="button" key={z.id} className={'sala sala-' + (nivelRiesgo(indice) || 'sin')} aria-pressed={z.id === elegida} onClick={() => onElegir(z.id)}>
        <span className="salaeje" aria-hidden="true">{z.id.replace(/^Z-/, '')}</span>
        <DibujoZona nombre={z.nombre}/><span className="salatexto"><strong>{z.nombre}</strong><Nivel indice={indice}/>
          {texto && <small className="salanota">{texto}</small>}</span></button>;
    })}</div>
    <div className="planocajetin"><span><small>Obra</small>{obra}</span><span><small>Hora</small>{hora}:00</span><span><small>Lámina</small>Esquema sin escala, no indica la ubicación real</span></div>
  </div>;
}
