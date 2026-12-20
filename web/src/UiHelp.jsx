import React, { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import { Info, X } from 'lucide-react';

// Ayuda contextual. Se abre al pasar el mouse, con clic o con teclado. `texto` muestra un botón con etiqueta visible.
export function InfoHelp({ label, children, texto }) {
  const [open, setOpen] = useState(false);
  const [hover, setHover] = useState(false);
  const visible = open || hover;
  const ref = useRef(null);
  const body = useRef(null);
  const id = useId();
  useEffect(() => {
    if (!visible) return;
    const cerrar = () => { setOpen(false); setHover(false); };
    const outside = e => { if (!ref.current?.contains(e.target)) cerrar(); };
    const escape = e => { if (e.key === 'Escape') { cerrar(); e.stopPropagation(); } };
    document.addEventListener('pointerdown', outside);
    ref.current?.addEventListener('keydown', escape);
    const el = ref.current;
    return () => { document.removeEventListener('pointerdown', outside); el?.removeEventListener('keydown', escape); };
  }, [visible]);
  // Mantiene el texto dentro de la pantalla cuando el icono está cerca de un borde.
  useLayoutEffect(() => {
    const el = body.current;
    if (!visible || !el) return;
    el.style.translate = '';
    const { left, right } = el.getBoundingClientRect();
    const limite = document.documentElement.clientWidth - 12;
    const dx = right > limite ? limite - right : left < 12 ? 12 - left : 0;
    if (dx) el.style.translate = Math.round(dx) + 'px 0';
  }, [visible]);
  return <span className="infohelp" ref={ref}
    onPointerEnter={e => { if (e.pointerType === 'mouse') setHover(true); }} onPointerLeave={() => setHover(false)}>
    <button type="button" className={texto ? 'infohelptexto' : undefined} aria-label={texto ? undefined : 'Información sobre ' + label}
      aria-expanded={visible} aria-controls={id}
      onClick={() => { setOpen(!open); setHover(false); }}><Info size={16} aria-hidden="true"/>{texto}</button>
    <span id={id} ref={body} className="infohelpbody" hidden={!visible}><strong>{label}</strong><span>{children}</span></span>
  </span>;
}

export function UiDialog({ open, onClose, title, children, className = '' }) {
  const ref = useRef(null);
  const previous = useRef(null);
  const closeButton = useRef(null);
  useEffect(() => {
    const dialog = ref.current;
    if (open && !dialog.open) {
      previous.current = document.activeElement;
      dialog.showModal();
      closeButton.current?.focus();
    } else if (!open && dialog.open) dialog.close();
  }, [open]);
  function closed() {
    onClose();
    if (previous.current?.isConnected) previous.current.focus();
  }
  return <dialog ref={ref} className={'uidialog ' + className} aria-label={title} onClose={closed}
    onClick={e => { if (e.target === e.currentTarget) ref.current.close(); }}>
    <div className="uidialoginner">
      <header className="uidialoghead"><h2>{title}</h2>
        <button ref={closeButton} type="button" onClick={() => ref.current.close()} aria-label="Cerrar"><X size={20} aria-hidden="true"/></button>
      </header>
      {children}
    </div>
  </dialog>;
}
