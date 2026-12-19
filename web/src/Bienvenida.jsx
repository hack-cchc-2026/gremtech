import React from 'react';
import { ArrowRight, BellRing, Building2, Map, Scale } from 'lucide-react';
import { EmpresaSelector } from './EmpresaGate';
import { Marca } from './Logo';
import { SlideNav, useSlides } from './Slides';

const accesos = [
  { id: 'risk', icon: Map, label: 'Revisar riesgos' },
  { id: 'live', ancla: 'alertas', icon: BellRing, label: 'Consultar alertas' },
  { id: 'scenarios', icon: Scale, label: 'Comparar escenarios' },
  { id: 'area', icon: Building2, label: 'Ver la obra desde arriba' }
];
const pasos = [
  { titulo: 'Observa la obra', texto: 'Las cámaras detectan riesgos en cada zona. El video se muestra censurado para proteger a las personas.' },
  { titulo: 'Estima el riesgo', texto: 'El mapa muestra el nivel de riesgo estimado de cada zona, hora por hora, según el plan de trabajo.' },
  { titulo: 'La decisión es tuya', texto: 'Ninguna restricción se envía al equipo sin que una persona la apruebe.' },
  { titulo: 'Todo a mano', texto: 'Abajo están riesgos, alertas, cámara y escenarios. Arriba a la derecha, las alertas y lo que falta por hacer. El agente te explica cada sección.' }
];
const titulos = ['Bienvenida', ...pasos.map(p => p.titulo), 'Accesos directos'];

const Herramientas = () => <svg viewBox="0 0 96 96" aria-hidden="true">
  <g transform="rotate(45 48 48)"><g className="destornillador">
    <path className="relleno" d="M42 6h12l4 5v23l-4 5H42l-4-5V11Z"/><path d="M45 13v19M51 13v19"/><path className="relleno" d="M45.5 39h5v35l3 6v8h-11v-8l3-6Z"/></g></g>
  <g transform="rotate(-45 48 48)"><g className="martillo">
    <path className="relleno" d="M43.5 29h9v57a4.5 4.5 0 0 1-9 0Z"/>
    <path className="relleno" d="M34 11h22c9 0 16 5 20 14-7-4-13-5-20-4v9H40v-5h-6Z"/><path className="relleno" d="M24 8h10v19H24a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2Z"/></g></g>
</svg>;
const Libro = () => <svg viewBox="0 0 96 96" aria-hidden="true">
  <path className="relleno" d="M48 26C38 18 24 16 10 18v54c14-2 28 0 38 8 10-8 24-10 38-8V18c-14-2-28 0-38 8Z"/>
  <path d="M48 26v54M19 31c7-.5 14 .5 20 3.500M19 43c7-.5 14 .5 20 3.500M19 55c7-.5 14 .5 20 3.500"/>
  <path className="marcador" d="M62 14h14v36l-7-7-7 7Z"/>
</svg>;

export default function Bienvenida({ go, empresa, empresas, onChangeEmpresa, legacy }) {
  const { i, ir, gestos, clase } = useSlides(titulos.length);
  const paso = pasos[i - 1];
  const entrar = () => go('home');
  return <div className="bienvenida" {...gestos}>
    <div className="bienvenidamarca"><Marca intro inversa detalle={i === 0 ? 'Prevención de riesgos en obra' : undefined} etiqueta="gremtech, prevención de riesgos en obra"/></div>
    <div className="bienvenidapanel">
      <div className="bienvenidatop">
        {i > 0 && i < titulos.length - 1 && <button type="button" className="saltarintro" onClick={entrar}>Saltar tutorial</button>}</div>
      <section key={i} className={'bienvenidaslide' + clase} aria-label={titulos[i]}>
        {i === 0 ? <>
          <h1>Supervisa tu obra y anticipa los riesgos</h1>
          {!legacy && <EmpresaSelector empresas={empresas} empresa={empresa} onChange={onChangeEmpresa}/>}
          <div className="entradas">
            <button type="button" className="entrada entradaobra" onClick={entrar}><Herramientas/><strong>Entrar a la obra</strong><span>Estado, riesgos y alertas</span></button>
            <button type="button" className="entrada entradatutorial" onClick={() => ir(1)}><Libro/><strong>Tutorial</strong><span>Conoce la plataforma</span></button>
          </div>
        </> : paso ? <><h1>{paso.titulo}</h1><p>{paso.texto}</p></> : <>
          <h1>¿Qué necesitas revisar?</h1>
          <div className="bienvenidaelige">{accesos.map(({ id, ancla, icon: Icon, label }) => <button type="button" key={id} onClick={() => go(id, ancla)}>
            <Icon size={22} aria-hidden="true"/><span>{label}</span><ArrowRight size={18} aria-hidden="true"/></button>)}</div></>}
      </section>
      {i > 0 && <SlideNav titulos={titulos} i={i} ir={ir} proximo="Siguiente" final={{ texto: 'Entrar', onClick: entrar }}/>}
    </div>
    <figure className="bienvenidafoto"><img src="/obra-portada.png" alt="" data-paso={i}/><figcaption>Fotografía ilustrativa</figcaption></figure>
  </div>;
}
