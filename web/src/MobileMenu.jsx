import React, { useEffect, useRef, useState } from 'react';
import { Menu, X } from 'lucide-react';
import { secciones } from './secciones';

export default function MobileMenu({ pages, icons, current, onNavigate }) {
  const [open, setOpen] = useState(false);
  const dialog = useRef(null);
  const trigger = useRef(null);
  const close = useRef(null);
  const navegando = useRef(false);

  useEffect(() => {
    const el = dialog.current;
    if (open && !el.open) { el.showModal(); close.current?.focus(); }
    else if (!open && el.open) el.close();
  }, [open]);

  useEffect(() => {
    const query = window.matchMedia('(min-width: 1101px)');
    const changed = () => { if (query.matches) setOpen(false); };
    query.addEventListener('change', changed);
    return () => query.removeEventListener('change', changed);
  }, []);

  // El evento "close" puede llegar tarde: el estado se actualiza al cerrar, sin esperarlo.
  function cerrar() { dialog.current.close(); setOpen(false); }
  function closed() {
    const eligioSeccion = navegando.current;
    navegando.current = false;
    if (dialog.current?.open) return;
    setOpen(false);
    if (!eligioSeccion && window.matchMedia('(max-width: 1100px)').matches) trigger.current?.focus({ preventScroll: true });
  }
  return <div className="mobilemenumount">
    <button ref={trigger} className="mobilemenutrigger" type="button" aria-haspopup="dialog"
      aria-expanded={open} aria-controls="mobile-navigation" onClick={() => setOpen(true)}>
      <Menu size={21} aria-hidden="true"/> <span>Menú</span>
    </button>
    <dialog id="mobile-navigation" ref={dialog} className="mobilemenudialog" aria-label="Secciones de la aplicación"
      onClose={closed} onClick={e => { if (e.target === e.currentTarget) cerrar(); }}>
      <div className="mobilemenupanel">
        <div className="mobilemenuhead"><strong>¿Dónde quieres ir?</strong>
          <button ref={close} type="button" onClick={cerrar} aria-label="Cerrar menú"><X size={21} aria-hidden="true"/></button>
        </div>
        <div className="mobilemenulinks" role="navigation" aria-label="Secciones de la aplicación">
          {pages.map(([id, label]) => { const Icon = icons[id]; return <button type="button" key={id}
            aria-current={id === current ? 'page' : undefined}
            onClick={() => { navegando.current = true; cerrar(); onNavigate(id); }}>
            <Icon size={19} aria-hidden="true"/><span>{label}<small>{secciones[id].resumen}</small></span>
          </button>; })}
        </div>
      </div>
    </dialog>
  </div>;
}
