import React, { useEffect, useRef, useState } from 'react';
import { Braces, ChevronDown, Download, FileSpreadsheet, FileText, Search, SlidersHorizontal, X } from 'lucide-react';
import { AlertReview } from './AlertReview';
import { alertLevel } from './pendientes.js';
import { haceCuanto, nombreAlerta } from './camaraVivo.js';
import { alertasCsv, alertasHtml, alertasJson, describirFiltro, filtrarAlertas, filtroVacio, filtrosActivos, nombresNivel, opcionesFiltro } from './alertasFiltro.js';
import { descargar, imprimirHtml } from './descargas.js';
import './alertas-lista.css';

const POR_PAGINA = 15;
const escritorio = () => typeof window !== 'undefined' && window.matchMedia?.('(min-width: 821px)').matches;

// Página de alertas: buscar, filtrar, abrir una para evaluarla y exportar lo filtrado.
export default function AlertasLista({ alerts, reviews, vistas, zones = [], escenas = [], obra, pedido, onVer }) {
  const [f, setF] = useState(filtroVacio);
  const [abierta, setAbierta] = useState(pedido?.item ?? null);
  const [mostrar, setMostrar] = useState(POR_PAGINA);
  const [filtrosVisibles, setFiltrosVisibles] = useState(escritorio);
  const [ahora, setAhora] = useState(Date.now());
  const lista = filtrarAlertas(alerts, f, { reviews, vistas, zones });
  const op = opcionesFiltro(alerts, zones, reviews);
  const activos = filtrosActivos(f);
  const refs = useRef({});
  useEffect(() => { const t = setInterval(() => setAhora(Date.now()), 15000); return () => clearInterval(t); }, []);
  // Llegar desde la cámara o la campana abre esa alerta, aunque un filtro la escondiera.
  useEffect(() => {
    if (!pedido?.item) return;
    setF(filtroVacio); setAbierta(pedido.item);
    setTimeout(() => refs.current[pedido.item]?.scrollIntoView({ block: 'start', behavior: 'smooth' }), 80);
  }, [pedido]);
  useEffect(() => { if (abierta) onVer?.(abierta); }, [abierta]);
  useEffect(() => { setMostrar(POR_PAGINA); }, [f]);
  const cambiar = (k, v) => setF(old => ({ ...old, [k]: v }));
  const base = 'gremtech-alertas-' + new Date().toISOString().slice(0, 10);
  const exportar = {
    csv: () => descargar(base + '.csv', alertasCsv(lista, reviews), 'text/csv;charset=utf-8'),
    json: () => descargar(base + '.json', alertasJson(lista, f, reviews), 'application/json'),
    pdf: () => imprimirHtml(base, alertasHtml(lista, { filtro: f, zones, obra, reviews }))
  };
  const niveles = ['todas', 'alto', 'medio', 'bajo', 'descartada'];

  return <div className="alertaslista">
    <div className="alis-buscar">
      <Search size={18} aria-hidden="true"/>
      <input type="search" value={f.texto} onChange={e => cambiar('texto', e.target.value)} placeholder="Buscar por tipo, zona o texto" aria-label="Buscar alertas"/>
      {f.texto && <button type="button" className="alis-limpiartexto" onClick={() => cambiar('texto', '')} aria-label="Borrar la búsqueda"><X size={16} aria-hidden="true"/></button>}
      <button type="button" className={'alis-botonfiltros' + (filtrosVisibles ? ' activo' : '')} aria-expanded={filtrosVisibles} onClick={() => setFiltrosVisibles(v => !v)}>
        <SlidersHorizontal size={17} aria-hidden="true"/><span>Filtros</span>{activos > 0 && <b>{activos}</b>}</button>
    </div>

    {filtrosVisibles && <div className="alis-filtros">
      <div className="alis-niveles" role="group" aria-label="Nivel">{niveles.map(n => <button type="button" key={n} aria-pressed={f.nivel === n}
        className={'alis-chip alis-n-' + n.replace(' ', '')} onClick={() => cambiar('nivel', n)}>
        {n === 'todas' ? 'Todas' : nombresNivel[n]}<small>{n === 'todas' ? alerts.length : op.niveles[n] || 0}</small></button>)}</div>
      <div className="alis-selects">
        <label>Zona<select value={f.zona} onChange={e => cambiar('zona', e.target.value)}><option value="todas">Todas</option>
          {op.zonas.map(z => <option key={z.id} value={z.id}>{z.nombre} ({z.veces})</option>)}</select></label>
        <label>Tipo<select value={f.tipo} onChange={e => cambiar('tipo', e.target.value)}><option value="todos">Todos</option>
          {op.tipos.map(t => <option key={t.codigo} value={t.codigo}>{t.nombre} ({t.veces})</option>)}</select></label>
        <label>Estado<select value={f.estado} onChange={e => cambiar('estado', e.target.value)}><option value="todas">Todas</option>
          <option value="nuevas">Sin abrir</option><option value="sin_revisar">Sin evaluar</option><option value="revisadas">Ya evaluadas</option></select></label>
      </div>
    </div>}

    <div className="alis-resultado">
      <p role="status"><b>{lista.length}</b> de {alerts.length} · <span>{describirFiltro(f, zones)}</span>
        {activos > 0 && <button type="button" className="alis-limpiar" onClick={() => setF(filtroVacio)}>Quitar filtros</button>}</p>
      <details className="alis-exportar">
        <summary><Download size={16} aria-hidden="true"/> Exportar<ChevronDown size={15} aria-hidden="true"/></summary>
        <div className="alis-exportarmenu" onClick={e => e.target.closest('button') && e.currentTarget.parentElement.removeAttribute('open')}>
          <small>{lista.length} alerta{lista.length === 1 ? '' : 's'} con el filtro actual</small>
          <button type="button" onClick={exportar.pdf} disabled={!lista.length}><FileText size={17} aria-hidden="true"/> PDF para imprimir</button>
          <button type="button" onClick={exportar.csv} disabled={!lista.length}><FileSpreadsheet size={17} aria-hidden="true"/> Planilla CSV</button>
          <button type="button" onClick={exportar.json} disabled={!lista.length}><Braces size={17} aria-hidden="true"/> Datos JSON</button>
        </div>
      </details>
    </div>

    {lista.length ? <ul className="alis-items">{lista.slice(0, mostrar).map(a => {
      const nivel = alertLevel(a, reviews);
      const open = abierta === a.id;
      return <li key={a.id} ref={el => { refs.current[a.id] = el; }} className={'alis-item alis-n-' + nivel.replace(' ', '') + (open ? ' abierta' : '')}>
        <button type="button" className="alis-fila" aria-expanded={open} onClick={() => setAbierta(open ? null : a.id)}>
          <i className="alis-barra" aria-hidden="true"/>
          <span className="alis-texto"><strong>{nombreAlerta(a)}{!vistas.values[a.id] && <em className="alis-nueva">nueva</em>}</strong><small>{a.mensaje}</small></span>
          <span className="alis-meta"><span className="alis-zona">{a.zona || '—'}</span><small>{haceCuanto(a.ts, ahora)}</small></span>
          <span className={'alis-nivel alis-n-' + nivel.replace(' ', '')}>{nombresNivel[nivel] || nivel}</span>
          <ChevronDown size={18} className="alis-flecha" aria-hidden="true"/>
        </button>
        {open && <div className="alis-detalle"><AlertReview alert={a} reviews={reviews} escenas={escenas}/></div>}
      </li>;
    })}</ul> : <div className="alis-vacio"><Search size={26} aria-hidden="true"/><strong>No hay alertas con estos filtros</strong>
      <button type="button" className="secondary" onClick={() => setF(filtroVacio)}>Quitar filtros</button></div>}
    {lista.length > mostrar && <div className="alis-mas"><button type="button" className="secondary" onClick={() => setMostrar(m => m + POR_PAGINA)}>
      Ver {Math.min(POR_PAGINA, lista.length - mostrar)} más ({lista.length - mostrar} restantes)</button></div>}
  </div>;
}
