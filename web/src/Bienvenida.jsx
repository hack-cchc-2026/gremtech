import React, { useEffect, useMemo, useRef, useState } from 'react';
import { EmpresaSelector } from './EmpresaGate';
import { api } from './backend';
import { Arquitectura, ContextoObra } from './ContextoObra';
import './inicio-juego.css';

// Pantalla de inicio con forma de menú de videojuego: fondo de la obra en penumbra, opciones en columna y un panel
// que muestra lo que hay detrás de la opción marcada. Se recorre con el ratón, con el dedo o con ↑ ↓ y Enter.
export default function Bienvenida({ go, empresa, empresas, onChangeEmpresa, legacy, plan: planApp }) {
  const [plan, setPlan] = useState(planApp);
  // En la bienvenida la app aún no se conecta; solo se pide el plan para contar de qué se trata la obra.
  useEffect(() => {
    if (!empresa && !legacy) return;
    let vigente = true;
    api('/plan').then(p => { if (vigente && p?.obra) setPlan(p); }).catch(() => {});
    return () => { vigente = false; };
  }, [empresa, legacy]);
  const nombreEmpresa = empresas?.find(e => e.id === empresa)?.nombre;
  const opciones = useMemo(() => [
    { id: 'entrar', label: 'Entrar a la obra', accion: () => go('home'),
      resumen: 'Estado de la obra, alertas y tareas del día. Lo urgente aparece primero.' },
    { id: 'arriba', label: 'Obra desde arriba', accion: () => go('area'),
      resumen: 'Elige una zona en el plano y recórrela en 3D, con la cámara superior censurada.' },
    { id: 'obra', label: 'La obra', panel: true, resumen: 'De qué se trata la obra de hoy.' },
    { id: 'plataforma', label: 'Cómo funciona', panel: true, resumen: 'La arquitectura de la plataforma, de la cámara a la decisión.' },
    ...(!legacy && empresas?.length ? [{ id: 'empresa', label: 'Empresa', panel: true, resumen: 'Cambia la empresa activa.' }] : [])
  ], [go, legacy, empresas]);
  const [activa, setActiva] = useState(0);
  const botones = useRef([]);
  const opcion = opciones[Math.min(activa, opciones.length - 1)];
  function mover(n) { const i = (n + opciones.length) % opciones.length; setActiva(i); botones.current[i]?.focus(); }
  function tecla(e) {
    if (e.key === 'ArrowDown') { e.preventDefault(); mover(activa + 1); }
    if (e.key === 'ArrowUp') { e.preventDefault(); mover(activa - 1); }
  }
  useEffect(() => { botones.current[0]?.focus({ preventScroll: true }); }, []);
  const polvo = useMemo(() => Array.from({ length: 18 }, (_, i) => ({
    left: (i * 37) % 100 + '%', top: (i * 53) % 100 + '%', delay: -(i * 1.7) + 's', dur: 14 + (i % 5) * 4 + 's', size: 1 + (i % 3) + 'px'
  })), []);

  return <div className="iniciojuego">
    <div className="ij-fondo" aria-hidden="true"/>
    <div className="ij-luz" aria-hidden="true"/>
    <div className="ij-polvo" aria-hidden="true">{polvo.map((p, i) => <i key={i} style={{ left: p.left, top: p.top, width: p.size, height: p.size, animationDelay: p.delay, animationDuration: p.dur }}/>)}</div>
    <div className="ij-grano" aria-hidden="true"/>

    <div className="ij-columna">
      <img className="ij-marca" src="/helmet.svg" alt=""/>
      <h1 className="ij-titulo"><span>Gremtech</span><small>Prevención de riesgos en obra</small></h1>
      <nav className="ij-menu" aria-label="Menú principal" onKeyDown={tecla}>
        {opciones.map((o, i) => <button key={o.id} type="button" ref={el => { botones.current[i] = el; }}
          className={'ij-opcion' + (i === activa ? ' activa' : '')} style={{ animationDelay: 0.5 + i * 0.09 + 's' }}
          aria-describedby="ij-detalle" aria-expanded={o.panel ? i === activa : undefined}
          onPointerEnter={e => { if (e.pointerType === 'mouse') setActiva(i); }} onFocus={() => setActiva(i)}
          onClick={() => { setActiva(i); o.accion?.(); }}>
          <span>{o.label}</span></button>)}
      </nav>
    </div>

    <section className={'ij-panel panel-' + opcion.id} id="ij-detalle" aria-live="polite" key={opcion.id}>
      {opcion.id === 'obra' ? <ContextoObra plan={plan} oscuro tareasMax={5}/>
        : opcion.id === 'plataforma' ? <><p className="ij-panelresumen">{opcion.resumen}</p><Arquitectura oscuro/></>
        : opcion.id === 'empresa' ? <div className="ij-empresa"><p className="ij-panelresumen">Los datos, las cámaras y el plan que ves dependen de la empresa activa.</p>
            <EmpresaSelector empresas={empresas} empresa={empresa} onChange={onChangeEmpresa}/></div>
        : <div className="ij-teaser"><p className="ij-panelresumen">{opcion.resumen}</p>
            {plan?.obra?.nombre && <p className="ij-obra">{plan.obra.nombre}{plan.zonas?.length ? ' · ' + plan.zonas.length + ' zonas' : ''}</p>}
            <button type="button" className="ij-continuar" onClick={opcion.accion}>Continuar</button></div>}
    </section>

    <footer className="ij-pie">
      <span className="ij-teclas" aria-hidden="true"><kbd>↑</kbd><kbd>↓</kbd> Elegir <kbd>Enter</kbd> Aceptar</span>
      {nombreEmpresa && <span>Empresa · {nombreEmpresa}</span>}
      <span>Hack 2026 · CChC</span>
    </footer>
  </div>;
}
