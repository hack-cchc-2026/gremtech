import React, { useEffect, useRef, useState } from 'react';
import { ArrowDown, BarChart3, Braces, FileSpreadsheet, FileText, Presentation, Sparkles, X } from 'lucide-react';
import metricas from './metricas.json';
import { estadoMetrica, fechaMetrica, valorMetrica } from './metricas.js';
import { DibujoZona } from './PlanoObra';
import { aCsv, aJson, datosPlan, formato, htmlInforme, svgLamina } from './resumenPlan.js';
import { roleLabels } from './Roles';
import { descargar, imprimirHtml } from './descargas.js';
import './plan-resumen.css';

const reducido = () => typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;

// Se marca visible la primera vez que la sección entra en pantalla: ahí parten los números y aparece el contenido.
function useVisible(raiz) {
  const ref = useRef(null);
  const [visible, setVisible] = useState(false);
  useEffect(() => {
    if (!ref.current || visible) return;
    const obs = new IntersectionObserver(([e]) => { if (e.isIntersecting) { setVisible(true); obs.disconnect(); } },
      { root: raiz?.current || null, threshold: 0.35 });
    obs.observe(ref.current);
    return () => obs.disconnect();
  }, [visible, raiz]);
  return [ref, visible];
}

// Número que sube hasta su valor final, como en los resúmenes anuales de las plataformas.
function Numero({ valor, activo, decimales = 0, sufijo = '', ms = 1400 }) {
  const [v, setV] = useState(0);
  useEffect(() => {
    if (!activo || !Number.isFinite(valor)) return;
    if (reducido()) { setV(valor); return; }
    let raf; const t0 = performance.now();
    const paso = t => { const k = Math.min(1, (t - t0) / ms); setV(valor * (1 - Math.pow(1 - k, 3))); if (k < 1) raf = requestAnimationFrame(paso); };
    raf = requestAnimationFrame(paso);
    return () => cancelAnimationFrame(raf);
  }, [activo, valor, ms]);
  if (!Number.isFinite(valor)) return <span className="planres-num">sin dato</span>;
  return <span className="planres-num">{v.toLocaleString('es-CL', { minimumFractionDigits: decimales, maximumFractionDigits: decimales })}{sufijo}</span>;
}

function Seccion({ raiz, tono, children, etiqueta }) {
  const [ref, visible] = useVisible(raiz);
  return <section ref={ref} className={'planres-sec tono-' + tono + (visible ? ' visible' : '')} aria-label={etiqueta}>
    <div className="planres-contenido">{typeof children === 'function' ? children(visible) : children}</div></section>;
}

async function laminaPng(svg) {
  const img = new Image();
  const url = URL.createObjectURL(new Blob([svg], { type: 'image/svg+xml' }));
  await new Promise((ok, mal) => { img.onload = ok; img.onerror = mal; img.src = url; });
  const c = document.createElement('canvas'); c.width = 2400; c.height = 1350;
  c.getContext('2d').drawImage(img, 0, 0, c.width, c.height); URL.revokeObjectURL(url);
  return new Promise(ok => c.toBlob(ok, 'image/png'));
}

// Botón de la barra superior. La primera vez (y con cada propuesta nueva) muestra una burbuja que explica
// para qué sirve y se desvanece sola.
export function AccesoPlan({ rec, onAbrir }) {
  const clave = 'gremtech:burbujaplan:' + (rec?.id || 'sin');
  const [burbuja, setBurbuja] = useState(false);
  useEffect(() => {
    let visto = false;
    try { visto = sessionStorage.getItem(clave) === '1'; sessionStorage.setItem(clave, '1'); } catch { /* sin almacenamiento */ }
    if (visto) return;
    setBurbuja(true);
    const t = setTimeout(() => setBurbuja(false), 9000);
    return () => clearTimeout(t);
  }, [clave]);
  const ajustado = rec?.estado === 'aprobada';
  const texto = ajustado ? 'Plan ajustado' : 'Plan recomendado';
  return <span className="accesoplanwrap">
    <button type="button" className={'accesoplan' + (ajustado ? ' ajustado' : rec?.estado === 'borrador' ? ' nuevo' : '')}
      onClick={() => { setBurbuja(false); onAbrir(); }} title="Resumen del plan que propone la IA y métricas del proyecto" aria-label={texto + ': resumen del plan que propone la IA y métricas del proyecto'}>
      <Sparkles size={16} aria-hidden="true"/><span>{texto}</span></button>
    {burbuja && <span className="accesoplan-burbuja" role="status" onClick={() => setBurbuja(false)}>
      <b>{rec ? (ajustado ? 'Tu plan ajustado' : 'La IA tiene un plan') : 'Plan con IA'}</b>
      {rec ? 'Toca aquí para ver cuánto baja el riesgo, qué cambia y exportarlo.' : 'Toca aquí para pedir un plan que baje el riesgo de la jornada.'}</span>}
  </span>;
}

const etiquetasMetrica = { 'sin-medir': 'Sin medir', registrada: 'Registrada', cumple: 'Cumple la meta', fuera: 'Fuera de meta' };

// Métricas del proyecto, junto al plan: con qué se mide que la plataforma funciona (antes era una sección aparte).
function MetricasPlan({ raiz }) {
  const medidas = metricas.metricas.filter(m => estadoMetrica(m) !== 'sin-medir').length;
  return <Seccion raiz={raiz} tono="pizarra" etiqueta="Métricas">{() => <div className="planres-metricas" id="planres-metricas">
    <p className="planres-eyebrow"><BarChart3 size={16} aria-hidden="true"/> Cómo lo medimos</p>
    <p className="planres-sub"><b>{medidas} de {metricas.metricas.length}</b> indicadores con medición registrada. Cada número trae su meta, su método y su fuente.</p>
    {metricas.categorias.map(c => <div key={c.id} className="planres-metgrupo"><h3>{c.nombre}<small>{c.descripcion}</small></h3>
      <ul>{metricas.metricas.filter(m => m.categoria === c.id).map(m => { const estado = estadoMetrica(m); return <li key={m.id} className={'met-' + estado}>
        <span className="planres-metnombre">{m.nombre}</span><b>{valorMetrica(m)}</b>
        <span className="planres-metestado">{etiquetasMetrica[estado]}</span>
        <details><summary>Meta: {m.meta}</summary><p>{m.metodo}</p><p><strong>Responsable</strong> · {m.responsable} · <strong>Fuente</strong> · {m.fuente}
          {estado !== 'sin-medir' && <> · {fechaMetrica(m.fecha)}</>}</p></details></li>; })}</ul></div>)}
  </div>}</Seccion>;
}

export default function PlanResumen({ abierto, onCerrar, rec, recs, cells, alerts, zones, tareas = [], obra, fecha, onGenerar, go }) {
  const raiz = useRef(null);
  const [generando, setGenerando] = useState(false);
  useEffect(() => {
    if (!abierto) return;
    const tecla = e => { if (e.key === 'Escape') onCerrar(); };
    document.addEventListener('keydown', tecla);
    document.body.classList.add('con-planres');
    raiz.current?.focus();
    return () => { document.removeEventListener('keydown', tecla); document.body.classList.remove('con-planres'); };
  }, [abierto]);
  if (!abierto) return null;
  const d = datosPlan({ rec, recs, cells, alerts, zones, tareas, obra, fecha });
  const base = 'gremtech-' + (d.titulo === 'Plan ajustado' ? 'plan-ajustado' : 'plan-recomendado') + (d.id ? '-' + d.id : '');
  const maxJornada = Math.max(...d.jornada.map(j => j.indice), 1e-9);
  const maxEsc = Math.max(...d.escenarios.map(s => s.riesgo), 1e-9);
  const movidas = new Set(d.horasMovidas.flatMap(h => [h.de, h.a]));
  const exportar = {
    csv: () => descargar(base + '.csv', aCsv(d), 'text/csv;charset=utf-8'),
    json: () => descargar(base + '.json', aJson(d, rec), 'application/json'),
    pdf: () => imprimirHtml(base, htmlInforme(d)),
    lamina: async () => descargar(base + '-lamina.png', await laminaPng(svgLamina(d)), 'image/png')
  };

  return <div className="planres" role="dialog" aria-modal="true" aria-label={d.titulo} ref={raiz} tabIndex={-1}>
    <button type="button" className="planres-cerrar" onClick={onCerrar} aria-label="Cerrar el resumen"><X size={20} aria-hidden="true"/></button>
    <Seccion raiz={raiz} tono="portada" etiqueta="Portada">{() => <>
      <p className="planres-eyebrow">Gremtech · {obra}</p>
      <h2 className="planres-titulo"><Sparkles size={30} aria-hidden="true"/> {d.titulo}</h2>
      <p className="planres-sub">{rec ? d.nombre : 'Todavía no hay una propuesta para esta jornada.'}</p>
      {rec && d.esEjemplo && <span className="planres-ejemplo">Datos de ejemplo</span>}
      {rec ? <p className="planres-desliza"><ArrowDown size={18} aria-hidden="true"/> Desliza para ver el resumen</p>
        : <button type="button" className="planres-boton" disabled={generando} onClick={async () => { setGenerando(true); try { await onGenerar(); } finally { setGenerando(false); } }}>
          {generando ? 'Buscando la mejor opción…' : 'Pedir un plan recomendado'}</button>}
      <button type="button" className="planres-irmetricas" onClick={() => document.getElementById('planres-metricas')?.scrollIntoView({ behavior: reducido() ? 'auto' : 'smooth', block: 'center' })}>
        <BarChart3 size={16} aria-hidden="true"/> Ver las métricas del proyecto</button>
    </>}</Seccion>
    {!rec && <MetricasPlan raiz={raiz}/>}
    {rec && <>
      <Seccion raiz={raiz} tono="verde" etiqueta="Riesgo">{v => <>
        <p className="planres-eyebrow">El riesgo de la jornada baja</p>
        <p className="planres-grande"><Numero valor={d.reduccionPct} activo={v} decimales={1} sufijo=" %"/></p>
        <div className="planres-antesdespues"><div><small>Hoy</small><b>{d.riesgoAntes !== null ? formato.pct(d.riesgoAntes, 3) : 'sin dato'}</b></div>
          <span aria-hidden="true">→</span><div><small>Con el plan</small><b>{d.riesgoDespues !== null ? formato.pct(d.riesgoDespues, 3) : 'sin dato'}</b></div></div>
        <p className="planres-nota">Probabilidad estimada de al menos un incidente en la jornada, según 5.000 simulaciones.</p>
      </>}</Seccion>
      <Seccion raiz={raiz} tono="amarillo" etiqueta="Plazo">{v => <>
        <p className="planres-eyebrow">Y la obra se atrasa</p>
        <p className="planres-grande"><Numero valor={d.atrasoH} activo={v} decimales={1} sufijo=" h"/></p>
        <p className="planres-sub">{d.terminoP50 ? 'Término estimado de la jornada: ' + d.terminoP50 : 'Sin estimación de término.'}</p>
      </>}</Seccion>
      <Seccion raiz={raiz} tono="coral" etiqueta="Zonas">{v => <>
        <p className="planres-eyebrow">Las zonas que más pesan</p>
        <ol className="planres-zonas">{d.zonasTop.map((z, i) => <li key={z.id} style={{ transitionDelay: (i * 150) + 'ms' }}>
          <DibujoZona nombre={z.nombre}/><div><strong>{z.nombre}</strong><span>{z.hora}:00 · índice <Numero valor={z.indice} activo={v} decimales={1}/></span></div></li>)}</ol>
      </>}</Seccion>
      <Seccion raiz={raiz} tono="pizarra" etiqueta="Alertas">{v => <>
        <p className="planres-eyebrow">Lo que vio la cámara hoy</p>
        <p className="planres-grande"><Numero valor={d.totalAlertas} activo={v}/> <small>alertas</small></p>
        <ul className="planres-barras">{d.alertasTipos.slice(0, 4).map((t, i) => <li key={t.codigo} style={{ transitionDelay: (i * 120) + 'ms' }}>
          <span>{t.nombre}</span><i aria-hidden="true"><i style={{ width: v ? Math.round(100 * t.veces / d.alertasTipos[0].veces) + '%' : 0 }}/></i><b>{t.veces}</b></li>)}</ul>
      </>}</Seccion>
      <Seccion raiz={raiz} tono="azul" etiqueta="Qué cambia">{v => <>
        <p className="planres-eyebrow">Qué cambia en terreno</p>
        <ul className="planres-cambios">{d.cambios.map(c => <li key={c}>{c}</li>)}
          {d.instrucciones.map(i => <li key={i.zona + i.desde}><b>{i.nombreZona}</b> de {i.desde} a {i.hasta}: solo {i.roles.map(r => roleLabels[r] || r).join(', ')}.
            {i.motivo && <small>{i.motivo}</small>}</li>)}</ul>
        <div className="planres-jornada" aria-label="Riesgo de la jornada por hora">{d.jornada.map(j => <div key={j.hora} className={movidas.has(j.hora) ? 'movida' : ''}>
          <i style={{ height: v ? Math.max(4, Math.round(100 * j.indice / maxJornada)) + '%' : 0 }}/><span>{j.hora}</span></div>)}</div>
        <p className="planres-nota">Barras: riesgo de la jornada por hora con el plan de hoy. En amarillo, las horas que el plan mueve.</p>
      </>}</Seccion>
      <Seccion raiz={raiz} tono="claro" etiqueta="Escenarios">{v => <>
        <p className="planres-eyebrow">Si las cosas cambian</p>
        <p className="planres-sub">Cada opción reorganiza la jornada distinto: menos riesgo suele costar horas.</p>
        <ul className="planres-escenarios">{d.escenarios.map((s, i) => <li key={s.id} className={s.actual ? 'actual' : s.elegido ? 'elegido' : ''} style={{ transitionDelay: (i * 120) + 'ms' }}>
          <span>{s.nombre}{s.elegido ? ' · recomendado' : ''}</span>
          <i aria-hidden="true"><i style={{ width: v ? Math.max(3, Math.round(100 * s.riesgo / maxEsc)) + '%' : 0 }}/></i>
          <b>{formato.pct(s.riesgo, 2)}</b><small>{formato.num(s.atraso)} h</small></li>)}</ul>
      </>}</Seccion>
      <MetricasPlan raiz={raiz}/>
      <Seccion raiz={raiz} tono="portada" etiqueta="Exportar">{() => <>
        <p className="planres-eyebrow">Llévatelo</p>
        <h2 className="planres-titulo">Exporta el {d.titulo.toLowerCase()}</h2>
        <div className="planres-exportar">
          <button type="button" onClick={exportar.pdf}><FileText size={22} aria-hidden="true"/><strong>Informe PDF</strong><small>Para imprimir o archivar</small></button>
          <button type="button" onClick={exportar.lamina}><Presentation size={22} aria-hidden="true"/><strong>Lámina para gerencia</strong><small>Imagen 16:9 para presentar</small></button>
          <button type="button" onClick={exportar.csv}><FileSpreadsheet size={22} aria-hidden="true"/><strong>Planilla CSV</strong><small>Se abre en Excel</small></button>
          <button type="button" onClick={exportar.json}><Braces size={22} aria-hidden="true"/><strong>Datos JSON</strong><small>Para otros sistemas</small></button>
        </div>
        {rec.estado === 'borrador' && <button type="button" className="planres-boton" onClick={() => { onCerrar(); go('scenarios', 'decidir'); }}>Revisar y decidir</button>}
      </>}</Seccion>
    </>}
  </div>;
}
