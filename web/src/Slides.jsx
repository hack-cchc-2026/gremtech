import React, { useEffect, useRef, useState } from 'react';
import { ArrowLeft, ArrowRight } from 'lucide-react';
import { InfoHelp } from './UiHelp';
import { secciones } from './secciones';

// Una idea por pantalla. Se avanza con botones, flechas del teclado o deslizando el dedo.
export function useSlides(total, inicio = 0) {
  const [estado, setEstado] = useState({ i: inicio, sentido: 0 });
  const i = Math.min(estado.i, total - 1);
  const toque = useRef(null);
  function ir(n) {
    if (n < 0 || n >= total || n === i) return;
    setEstado({ i: n, sentido: n > i ? 1 : -1 });
    if (window.scrollY > 0) window.scrollTo(0, 0);
  }
  useEffect(() => {
    const tecla = e => {
      if (e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey || e.shiftKey) return;
      if (e.target.closest?.('input,select,textarea,.matrixscroll,.tablascroll') || document.querySelector('dialog[open],.escenaoverlay')) return;
      if (e.key === 'ArrowRight') ir(i + 1);
      if (e.key === 'ArrowLeft') ir(i - 1);
    };
    window.addEventListener('keydown', tecla);
    return () => window.removeEventListener('keydown', tecla);
  });
  const gestos = {
    onTouchStart: e => {
      const zona = e.target.closest('input,select,textarea,canvas,dialog,.escenaoverlay,.matrixscroll,.tablascroll');
      toque.current = zona || e.touches.length > 1 ? null : [e.touches[0].clientX, e.touches[0].clientY];
    },
    onTouchEnd: e => {
      if (!toque.current) return;
      const dx = e.changedTouches[0].clientX - toque.current[0], dy = e.changedTouches[0].clientY - toque.current[1];
      toque.current = null;
      if (Math.abs(dx) > 60 && Math.abs(dx) > 2 * Math.abs(dy)) ir(i + (dx < 0 ? 1 : -1));
    }
  };
  return { i, ir, gestos, clase: estado.sentido > 0 ? ' slide-derecha' : estado.sentido < 0 ? ' slide-izquierda' : '' };
}

export function SlideNav({ titulos, i, ir, final, proximo = titulos[i + 1] }) {
  return <nav className="slidenav" aria-label="Avanzar por las pantallas">
    <button type="button" className="slideprev" onClick={() => ir(i - 1)} disabled={i === 0}><ArrowLeft size={20} aria-hidden="true"/><span>Anterior</span></button>
    <div className="slidepuntos"><div className="slidepuntosfila">{titulos.map((t, n) => <button type="button" key={t} title={t} aria-label={t + ', pantalla ' + (n + 1) + ' de ' + titulos.length}
      aria-current={n === i ? 'step' : undefined} onClick={() => ir(n)}><i aria-hidden="true"/></button>)}</div>
      <span className="slidemarca" aria-hidden="true" key={i}>{i + 1}/{titulos.length} · {titulos[i]}</span></div>
    {i < titulos.length - 1 ? <button type="button" className="slidenext" onClick={() => ir(i + 1)}><span>{proximo}</span><ArrowRight size={20} aria-hidden="true"/></button>
      : final ? <button type="button" className="slidenext" onClick={final.onClick}><span>{final.texto}</span><ArrowRight size={20} aria-hidden="true"/></button> : <span/>}
    <span className="sr-only" role="status">{titulos[i]}, pantalla {i + 1} de {titulos.length}</span>
  </nav>;
}

// Sección completa en slides. Cada slide: { id, titulo, ayuda, extra, libre, contenido }. `contenido` puede recibir `ir(id)`.
export default function Slides({ id, slides, destino, go, aviso, onPantalla }) {
  const visibles = slides.filter(Boolean);
  const indice = ancla => Math.max(0, visibles.findIndex(s => s.id === ancla));
  const { i, ir, gestos, clase } = useSlides(visibles.length, indice(destino?.ancla));
  const primero = useRef(true);
  useEffect(() => {
    if (primero.current) { primero.current = false; return; }
    ir(indice(destino?.ancla));
  }, [destino]);
  const { label, icon: Icon, intro, siguiente } = secciones[id];
  const slide = visibles[i];
  useEffect(() => { onPantalla?.(slide.id); }, [slide.id]);
  const irA = ancla => ir(indice(ancla));
  return <div className="slides" {...gestos}>
    <div className="slideseccion"><Icon size={22} aria-hidden="true"/><h1>{label}</h1>
      {intro && <InfoHelp label={'Para qué sirve ' + label}>{intro}</InfoHelp>}</div>
    {aviso}
    <section key={slide.id} className={'slide' + clase + (slide.libre ? ' slidelibre' : '')} aria-label={slide.titulo}>
      {!slide.libre && <header className="slidehead"><h2>{slide.titulo} {slide.ayuda && <InfoHelp label={slide.titulo}>{slide.ayuda}</InfoHelp>}</h2>{slide.extra}</header>}
      {typeof slide.contenido === 'function' ? slide.contenido(irA) : slide.contenido}
    </section>
    <SlideNav titulos={visibles.map(s => s.titulo)} i={i} ir={ir}
      final={siguiente && { texto: 'Ir a ' + secciones[siguiente].label, onClick: () => go(siguiente) }}/>
  </div>;
}

// Lista larga, un elemento a la vez. Recuerda el elemento aunque lleguen otros nuevos. `pedido.item`: elemento que se quiere abrir.
export function UnoPorUno({ items, nombre, children, pedido, onVer }) {
  const [actual, setActual] = useState(pedido?.item ?? null);
  useEffect(() => { if (pedido?.item) setActual(pedido.item); }, [pedido]);
  const i = Math.max(0, items.findIndex(x => x.id === actual));
  const visible = items[i].id;
  useEffect(() => { onVer?.(visible); }, [visible]);
  return <div className="unoporuno">
    <div key={items[i].id}>{children(items[i])}</div>
    {items.length > 1 && <div className="unonav"><button type="button" aria-label={nombre + ' anterior'} disabled={i === 0} onClick={() => setActual(items[i - 1].id)}><ArrowLeft size={18} aria-hidden="true"/></button>
      <span role="status">{nombre} {i + 1} de {items.length}</span>
      <button type="button" aria-label={nombre + ' siguiente'} disabled={i === items.length - 1} onClick={() => setActual(items[i + 1].id)}><ArrowRight size={18} aria-hidden="true"/></button></div>}
  </div>;
}
