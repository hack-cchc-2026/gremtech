// Búsqueda, filtros y exportación de la página de alertas. Sin React, para probarlo con node --test.
import { alertLevel } from './pendientes.js';
import { etiquetaAlerta, nombreAlerta } from './camaraVivo.js';

export const filtroVacio = { texto: '', nivel: 'todas', zona: 'todas', tipo: 'todos', estado: 'todas' };
export const nombresNivel = { alto: 'Alto', medio: 'Medio', bajo: 'Bajo', descartada: 'Descartada', 'sin dato': 'Sin dato' };

const normal = s => String(s ?? '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '');
const tiempo = a => { const t = Date.parse(a?.ts || ''); return Number.isFinite(t) ? t : 0; };
const sinReviews = { values: {} };

export function filtrosActivos(f) {
  return Object.keys(filtroVacio).filter(k => (f?.[k] ?? filtroVacio[k]) !== filtroVacio[k] && String(f[k]).trim() !== '').length;
}

// `reviews`: evaluación hecha en este navegador; `vistas`: alertas ya abiertas.
export function filtrarAlertas(alerts = [], f = filtroVacio, { reviews = sinReviews, vistas = sinReviews, zones = [] } = {}) {
  const palabras = normal(f.texto).split(/\s+/).filter(Boolean);
  const zonaNombre = id => zones.find(z => z.id === id)?.nombre || '';
  return alerts.filter(a => a && a.id).filter(a => {
    if (f.nivel !== 'todas' && alertLevel(a, reviews) !== f.nivel) return false;
    if (f.zona !== 'todas' && a.zona !== f.zona) return false;
    if (f.tipo !== 'todos' && a.codigo !== f.tipo) return false;
    if (f.estado === 'sin_revisar' && reviews.values[a.id]) return false;
    if (f.estado === 'revisadas' && !reviews.values[a.id]) return false;
    if (f.estado === 'nuevas' && vistas.values[a.id]) return false;
    if (!palabras.length) return true;
    const texto = normal([a.id, a.mensaje, a.codigo, nombreAlerta(a), a.zona, zonaNombre(a.zona)].join(' '));
    return palabras.every(p => texto.includes(p));
  }).sort((a, b) => tiempo(b) - tiempo(a));
}

// Opciones de cada filtro con su cantidad, para mostrar solo lo que existe.
export function opcionesFiltro(alerts = [], zones = [], reviews = sinReviews) {
  const contar = clave => {
    const m = new Map();
    for (const a of alerts) { const k = clave(a); if (k) m.set(k, (m.get(k) || 0) + 1); }
    return m;
  };
  const z = contar(a => a?.zona), t = contar(a => a?.codigo), n = contar(a => a && alertLevel(a, reviews));
  return {
    zonas: [...z.entries()].sort().map(([id, veces]) => ({ id, nombre: zones.find(x => x.id === id)?.nombre || id, veces })),
    tipos: [...t.entries()].sort((a, b) => b[1] - a[1]).map(([codigo, veces]) => ({ codigo, nombre: etiquetaAlerta[codigo] || codigo, veces })),
    niveles: Object.fromEntries(n)
  };
}

const fila = (a, reviews) => ({ id: a.id, fecha_hora: a.ts || '', tipo: nombreAlerta(a), codigo: a.codigo || '', zona: a.zona || '',
  nivel: nombresNivel[alertLevel(a, reviews)] || '', evaluada_en_este_equipo: reviews.values[a.id] ? 'si' : 'no', mensaje: a.mensaje || '' });

export function alertasCsv(lista, reviews = sinReviews) {
  const cols = ['id', 'fecha_hora', 'tipo', 'codigo', 'zona', 'nivel', 'evaluada_en_este_equipo', 'mensaje'];
  const celda = v => { const t = String(v ?? ''); return /[;"\n]/.test(t) ? '"' + t.replaceAll('"', '""') + '"' : t; };
  return '\ufeff' + [cols.join(';'), ...lista.map(a => { const f = fila(a, reviews); return cols.map(c => celda(f[c])).join(';'); })].join('\r\n') + '\r\n';
}

export const alertasJson = (lista, filtro, reviews = sinReviews) =>
  JSON.stringify({ generado: new Date().toISOString(), filtro, total: lista.length, alertas: lista.map(a => ({ ...a, nivel: alertLevel(a, reviews) })) }, null, 2);

const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

export function describirFiltro(f, zones = []) {
  const partes = [];
  if (f.texto?.trim()) partes.push('búsqueda «' + f.texto.trim() + '»');
  if (f.nivel !== 'todas') partes.push('nivel ' + (nombresNivel[f.nivel] || f.nivel).toLowerCase());
  if (f.zona !== 'todas') partes.push('zona ' + (zones.find(z => z.id === f.zona)?.nombre || f.zona));
  if (f.tipo !== 'todos') partes.push('tipo ' + (etiquetaAlerta[f.tipo] || f.tipo).toLowerCase());
  if (f.estado !== 'todas') partes.push({ sin_revisar: 'sin evaluar', revisadas: 'ya evaluadas', nuevas: 'sin abrir' }[f.estado] || f.estado);
  return partes.length ? partes.join(', ') : 'todas las alertas';
}

export function alertasHtml(lista, { filtro = filtroVacio, zones = [], obra = 'Obra', reviews = sinReviews } = {}) {
  const color = { Alto: '#d9534a', Medio: '#e4ad3a', Bajo: '#54bd91' };
  return `<!DOCTYPE html><html lang="es"><head><meta charset="utf-8"><title>Alertas · ${esc(obra)}</title><style>
body{font:12.5px/1.4 'Segoe UI',Inter,Arial,sans-serif;color:#182632;margin:26px 30px}h1{font-size:22px;margin:0}.cab{border-bottom:3px solid #172731;padding-bottom:8px;margin-bottom:12px}
.cab small{color:#576a76}table{width:100%;border-collapse:collapse}th{text-align:left;font-size:11px;text-transform:uppercase;letter-spacing:.06em;color:#576a76;border-bottom:2px solid #f5b942;padding:6px 6px}
td{border-bottom:1px solid #e1e6e9;padding:6px;vertical-align:top}td.n{font-weight:700}.nota{color:#576a76;font-size:11px;margin-top:14px}@media print{body{margin:12mm}}</style></head><body>
<div class="cab"><small>Gremtech · prevención de riesgos en obra · ${esc(obra)}</small><h1>Alertas: ${lista.length}</h1><small>Filtro: ${esc(describirFiltro(filtro, zones))} · ${esc(new Date().toLocaleString('es-CL'))}</small></div>
<table><thead><tr><th>Hora</th><th>Tipo</th><th>Zona</th><th>Nivel</th><th>Detalle</th></tr></thead><tbody>
${lista.map(a => { const f = fila(a, reviews); return `<tr><td>${esc(f.fecha_hora.slice(11, 16))}</td><td>${esc(f.tipo)}</td><td>${esc(f.zona)}</td><td class="n" style="color:${color[f.nivel] || '#576a76'}">${esc(f.nivel)}</td><td>${esc(f.mensaje)}</td></tr>`; }).join('')}
</tbody></table><p class="nota">Alertas generadas por la cámara y el motor de riesgo. El nivel refleja la evaluación hecha en este equipo cuando existe.</p></body></html>`;
}
