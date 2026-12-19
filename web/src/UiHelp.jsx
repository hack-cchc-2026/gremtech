import React, { useEffect, useId, useRef, useState } from 'react';
import { Info, X } from 'lucide-react';

export function InfoHelp({ label, children }) {
  const [open, setOpen] = useState(false);
  const ref = useRef(null);
  const id = useId();
  useEffect(() => {
    if (!open) return;
    const outside = e => { if (!ref.current?.contains(e.target)) setOpen(false); };
    const escape = e => { if (e.key === 'Escape') { setOpen(false); e.stopPropagation(); } };
    document.addEventListener('pointerdown', outside);
    ref.current?.addEventListener('keydown', escape);
    const el = ref.current;
    return () => { document.removeEventListener('pointerdown', outside); el?.removeEventListener('keydown', escape); };
  }, [open]);
  return <span className="infohelp" ref={ref}>
    <button type="button" aria-label={'Información sobre ' + label} aria-expanded={open} aria-controls={id}
      onClick={() => setOpen(!open)}><Info size={16} aria-hidden="true"/></button>
    <span id={id} className="infohelpbody" hidden={!open}><strong>{label}</strong><span>{children}</span></span>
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
