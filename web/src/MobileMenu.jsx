import React, { useEffect, useRef, useState } from 'react';
import { Menu, X } from 'lucide-react';

export default function MobileMenu({ pages, icons, current, onNavigate }) {
  const [open, setOpen] = useState(false);
  const dialog = useRef(null);
  const trigger = useRef(null);
  const close = useRef(null);

  useEffect(() => {
    const el = dialog.current;
    if (open && !el.open) { el.showModal(); close.current?.focus(); }
    else if (!open && el.open) el.close();
  }, [open]);

  useEffect(() => {
    const query = window.matchMedia('(min-width: 701px)');
    const changed = () => { if (query.matches) setOpen(false); };
    query.addEventListener('change', changed);
    return () => query.removeEventListener('change', changed);
  }, []);

  function closed() {
    setOpen(false);
    if (window.matchMedia('(max-width: 700px)').matches) trigger.current?.focus({ preventScroll: true });
  }
  return <div className="mobilemenumount">
    <button ref={trigger} className="mobilemenutrigger" type="button" aria-haspopup="dialog"
      aria-expanded={open} aria-controls="mobile-navigation" onClick={() => setOpen(true)}>
      <Menu size={21} aria-hidden="true"/> <span>Menú</span>
    </button>
    <dialog id="mobile-navigation" ref={dialog} className="mobilemenudialog" aria-label="Secciones de la aplicación"
      onClose={closed} onClick={e => { if (e.target === e.currentTarget) dialog.current.close(); }}>
      <div className="mobilemenupanel">
        <div className="mobilemenuhead"><strong>Centro de obra</strong>
          <button ref={close} type="button" onClick={() => dialog.current.close()} aria-label="Cerrar menú"><X size={21} aria-hidden="true"/></button>
        </div>
        <div className="mobilemenulinks" role="navigation" aria-label="Secciones de la aplicación">
          {pages.map(([id, label]) => { const Icon = icons[id]; return <button type="button" key={id}
            aria-current={id === current ? 'page' : undefined}
            onClick={() => { dialog.current.close(); onNavigate(id); }}>
            <Icon size={19} aria-hidden="true"/>{label}
          </button>; })}
        </div>
      </div>
    </dialog>
  </div>;
}
