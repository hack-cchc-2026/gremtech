// Resumen del plan recomendado (o ajustado, si ya se aprobó) y sus exportaciones: CSV, JSON, informe imprimible y lámina para gerencia.
// Solo usa datos que ya entregan el motor y el agente; nada se inventa. Sin React, para probarlo con node --test.
import { alertasPorTipo } from './camaraVivo.js';

const num = (n, d = 1) => Number(n || 0).toLocaleString('es-CL', { maximumFractionDigits: d, minimumFractionDigits: 0 });
const finito = n => typeof n === 'number' && Number.isFinite(n);
export const formato = { num, pct: (p, d = 2) => num(p * 100, d) + ' %' };

const nombreZona = (zones, id) => zones.find(z => z.id === id)?.nombre || id;
const textoCambio = (c, zones, tareas) => {
  const tarea = tareas.find(t => t.id === c?.tarea)?.nombre || c?.tarea || 'la tarea';
  if (c?.tipo === 'mover_hora') return 'Mover «' + tarea + '» de ' + c.de + ' a ' + c.a;
  if (c?.tipo === 'restringir_zona') return 'Restringir ' + nombreZona(zones, c.zona);
  return [c?.tipo, c?.tarea, c?.de && 'de ' + c.de, c?.a && 'a ' + c.a].filter(Boolean).join(' ').replaceAll('_', ' ');
};

export function datosPlan({ rec, recs = [], cells = [], alerts = [], zones = [], tareas = [], obra = 'Obra', fecha = '' } = {}) {
  const e = rec?.escenario || {};
  const riesgoDespues = finito(e.riesgo) ? e.riesgo : null;
  const reduccionPct = finito(e.reduccion_pct) ? e.reduccion_pct : null;
  const riesgoAntes = riesgoDespues !== null && reduccionPct !== null && reduccionPct < 100 ? riesgoDespues / (1 - reduccionPct / 100) : null;
  const maxPorZona = new Map();
  for (const c of cells) if (finito(c?.indice) && (!maxPorZona.has(c.zona) || c.indice > maxPorZona.get(c.zona).indice)) maxPorZona.set(c.zona, c);
  const zonasTop = [...maxPorZona.values()].sort((a, b) => b.indice - a.indice).slice(0, 3)
    .map(c => ({ id: c.zona, nombre: nombreZona(zones, c.zona), indice: c.indice, hora: c.hora }));
  const jornada = Array.from({ length: 10 }, (_, i) => {
    const hora = i + 8;
    const total = cells.filter(c => c?.hora === hora && finito(c.indice)).reduce((s, c) => s + c.indice, 0);
    return { hora, indice: total };
  });
  const horaDe = t => Number.parseInt(String(t || '').slice(0, 2), 10);
  const horasMovidas = (e.cambios || []).filter(c => c?.tipo === 'mover_hora').map(c => ({ de: horaDe(c.de), a: horaDe(c.a) }));
  // Escenarios del motor: cada uno es una forma de reorganizar la jornada con su riesgo y su atraso.
  const vistos = new Set();
  const escenarios = [];
  if (riesgoAntes !== null) escenarios.push({ id: 'actual', nombre: 'Plan actual, sin cambios', riesgo: riesgoAntes, atraso: 0, actual: true });
  for (const r of [rec, ...recs]) {
    const s = r?.escenario;
    if (!s || !finito(s.riesgo) || vistos.has(s.id || r.id)) continue;
    vistos.add(s.id || r.id);
    escenarios.push({ id: s.id || r.id, nombre: s.nombre || r.id, riesgo: s.riesgo, atraso: finito(s.atraso_h) ? s.atraso_h : 0,
      reduccion: finito(s.reduccion_pct) ? s.reduccion_pct : null, elegido: r === rec });
  }
  const tipos = alertasPorTipo(alerts);
  return {
    titulo: rec?.estado === 'aprobada' ? 'Plan ajustado' : 'Plan recomendado',
    estado: rec?.estado || null, id: rec?.id || null, obra, fecha,
    nombre: e.nombre || null, resumen: rec?.resumen || '', explicacion: rec?.explicacion || '',
    riesgoAntes, riesgoDespues, reduccionPct, ic95: Array.isArray(e.ic95) ? e.ic95 : null,
    atrasoH: finito(e.atraso_h) ? e.atraso_h : null, terminoP50: e.termino_p50 || null,
    cambios: (e.cambios || []).map(c => textoCambio(c, zones, tareas)),
    instrucciones: (rec?.instrucciones || []).map(i => ({ zona: i.zona, nombreZona: nombreZona(zones, i.zona), desde: i.desde, hasta: i.hasta,
      roles: i.roles_permitidos || [], motivo: i.motivo || i.mensaje_voz || '' })),
    citas: (rec?.citas || []).map(c => [c.fuente, c.referencia].filter(Boolean).join(' · ')),
    modelo: rec?.modelo || null, esEjemplo: Boolean(rec?.es_ejemplo),
    zonasTop, jornada, horasMovidas, escenarios,
    alertasTipos: tipos, totalAlertas: alerts.length
  };
}

// CSV con punto y coma (Excel en español lo abre en columnas) y BOM para los acentos.
export function aCsv(d) {
  const filas = [['seccion', 'dato', 'valor']];
  const add = (s, k, v) => filas.push([s, k, v ?? '']);
  add('plan', 'titulo', d.titulo); add('plan', 'obra', d.obra); add('plan', 'fecha', d.fecha); add('plan', 'escenario', d.nombre);
  add('plan', 'estado', d.estado);
  add('riesgo', 'riesgo_jornada_antes', d.riesgoAntes); add('riesgo', 'riesgo_jornada_despues', d.riesgoDespues);
  add('riesgo', 'reduccion_pct', d.reduccionPct); add('plazo', 'atraso_h', d.atrasoH); add('plazo', 'termino_p50', d.terminoP50);
  d.cambios.forEach((c, i) => add('cambio', String(i + 1), c));
  d.instrucciones.forEach(i => add('restriccion', i.zona + ' ' + i.desde + '-' + i.hasta, 'solo ' + i.roles.join(' / ') + (i.motivo ? ': ' + i.motivo : '')));
  d.zonasTop.forEach(z => add('zona_mas_riesgosa', z.id + ' ' + z.nombre, z.indice));
  d.alertasTipos.forEach(t => add('alertas', t.codigo, t.veces));
  d.escenarios.forEach(s => add('escenario', s.nombre, 'riesgo ' + s.riesgo + ' · atraso_h ' + s.atraso));
  const celda = v => { const t = String(v); return /[;"\n]/.test(t) ? '"' + t.replaceAll('"', '""') + '"' : t; };
  return '\ufeff' + filas.map(f => f.map(celda).join(';')).join('\r\n') + '\r\n';
}

export const aJson = (d, rec) => JSON.stringify({ generado: new Date().toISOString(), resumen: d, recomendacion: rec || null }, null, 2);

const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

// Informe para imprimir o guardar como PDF desde el diálogo del navegador.
export function htmlInforme(d) {
  const filas = (items, f) => items.length ? items.map(f).join('') : '<li class="vacio">Sin datos</li>';
  const max = Math.max(...d.escenarios.map(s => s.riesgo), 1e-9);
  return `<!DOCTYPE html><html lang="es"><head><meta charset="utf-8"><title>${esc(d.titulo)} · ${esc(d.obra)}</title><style>
body{font:13px/1.45 'Segoe UI',Inter,Arial,sans-serif;color:#182632;margin:28px 34px}h1{font-size:24px;margin:0}h2{font-size:15px;margin:22px 0 8px;padding-bottom:4px;border-bottom:2px solid #f5b942}
.cab{display:flex;justify-content:space-between;align-items:flex-end;border-bottom:3px solid #172731;padding-bottom:10px}.cab small{color:#576a76}
.kpis{display:grid;grid-template-columns:repeat(3,1fr);gap:10px;margin-top:14px}.kpi{border:1px solid #dce2e5;border-radius:8px;padding:10px}.kpi b{display:block;font-size:22px}
.kpi span{color:#576a76;font-size:12px}ul{margin:0;padding-left:18px}li{margin:3px 0}.vacio{color:#7a8b95}.esc{display:grid;grid-template-columns:1fr 2fr 70px;gap:8px;align-items:center;margin:4px 0}
.esc i{display:block;height:9px;background:#9fb1bb;border-radius:4px}.esc.elegido i{background:#2f8f63}.esc.actual i{background:#d9534a}.nota{color:#576a76;font-size:11.5px;margin-top:18px}
@media print{body{margin:12mm}}</style></head><body>
<div class="cab"><div><small>Gremtech · prevención de riesgos en obra</small><h1>${esc(d.titulo)}</h1><div>${esc(d.nombre || 'Sin escenario')}</div></div>
<small>${esc(d.obra)}<br>${esc(d.fecha)}${d.esEjemplo ? '<br><b>Datos de ejemplo</b>' : ''}</small></div>
<div class="kpis"><div class="kpi"><b>${d.reduccionPct !== null ? num(d.reduccionPct) + ' %' : 'sin dato'}</b><span>baja del riesgo de la jornada</span></div>
<div class="kpi"><b>${d.atrasoH !== null ? num(d.atrasoH) + ' h' : 'sin dato'}</b><span>atraso estimado${d.terminoP50 ? ' · término ' + esc(d.terminoP50) : ''}</span></div>
<div class="kpi"><b>${d.totalAlertas}</b><span>alertas de la jornada</span></div></div>
${d.resumen ? `<p>${esc(d.resumen)}</p>` : ''}
<h2>Riesgo de la jornada</h2><p>Antes: <b>${d.riesgoAntes !== null ? formato.pct(d.riesgoAntes, 3) : 'sin dato'}</b> · Con el plan: <b>${d.riesgoDespues !== null ? formato.pct(d.riesgoDespues, 3) : 'sin dato'}</b>
${d.ic95 ? ` (rango 95 %: ${formato.pct(d.ic95[0], 3)} a ${formato.pct(d.ic95[1], 3)})` : ''}</p>
<h2>Qué cambia</h2><ul>${filas(d.cambios, c => `<li>${esc(c)}</li>`)}${d.instrucciones.map(i => `<li>${esc(i.nombreZona)} de ${esc(i.desde)} a ${esc(i.hasta)}: solo ${esc(i.roles.join(', '))}. ${esc(i.motivo)}</li>`).join('')}</ul>
<h2>Cómo cambia la obra según el escenario</h2>${d.escenarios.map(s => `<div class="esc${s.elegido ? ' elegido' : ''}${s.actual ? ' actual' : ''}"><span>${esc(s.nombre)}</span>
<i style="width:${Math.max(4, Math.round(100 * s.riesgo / max))}%"></i><span>${num(s.atraso)} h</span></div>`).join('') || '<p class="vacio">Sin escenarios</p>'}
<h2>Zonas que más pesan</h2><ul>${filas(d.zonasTop, z => `<li>${esc(z.nombre)} (${esc(z.id)}): índice ${num(z.indice)} a las ${z.hora}:00</li>`)}</ul>
<h2>Alertas</h2><ul>${filas(d.alertasTipos, t => `<li>${esc(t.nombre)}: ${t.veces}</li>`)}</ul>
${d.citas.length ? `<h2>Normativa citada</h2><ul>${d.citas.map(c => `<li>${esc(c)}</li>`).join('')}</ul>` : ''}
<p class="nota">Estimaciones del modelo de simulación (Monte Carlo); no garantizan que un incidente ocurra o no. ${d.modelo ? 'Texto: ' + esc(d.modelo) + '.' : ''} Ninguna instrucción se envía sin la aprobación del jefe de obra.</p>
</body></html>`;
}

// Lámina 16:9 para gerencia: tres cifras y la comparación de escenarios, lista para pegar en una presentación.
const corto = (t, n) => t.length > n ? t.slice(0, n - 1).trimEnd() + '…' : t;

export function svgLamina(d) {
  const W = 1200, H = 675;
  const max = Math.max(...d.escenarios.map(s => s.riesgo), 1e-9);
  const kpi = (x, valor, texto, color) => `<g transform="translate(${x},170)"><rect width="330" height="150" rx="14" fill="#fff" stroke="#dce2e5"/>
<rect width="8" height="150" rx="4" fill="${color}"/><text x="30" y="78" font-size="52" font-weight="700" fill="#172731">${esc(valor)}</text>
<text x="30" y="118" font-size="20" fill="#576a76">${esc(texto)}</text></g>`;
  const filas = d.escenarios.slice(0, 5).map((s, i) => {
    const y = 400 + i * 48, w = Math.max(10, Math.round(560 * s.riesgo / max));
    const color = s.actual ? '#d9534a' : s.elegido ? '#2f8f63' : '#9fb1bb';
    return `<text x="60" y="${y + 20}" font-size="18" fill="#182632">${esc(corto(s.nombre, 40))}</text>
<rect x="470" y="${y + 4}" width="${w}" height="22" rx="6" fill="${color}"/><text x="${480 + w}" y="${y + 21}" font-size="16" fill="#576a76">${formato.pct(s.riesgo, 2)} · ${num(s.atraso)} h</text>`;
  }).join('');
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}" font-family="Segoe UI, Inter, Arial, sans-serif">
<rect width="${W}" height="${H}" fill="#f2f4f5"/><rect width="${W}" height="120" fill="#172731"/><rect y="120" width="${W}" height="5" fill="#f5b942"/>
<text x="60" y="58" font-size="18" fill="#f5d68f" letter-spacing="3">GREMTECH · ${esc(d.obra.toUpperCase())}</text>
<text x="60" y="96" font-size="34" font-weight="700" fill="#fff">${esc(corto(d.titulo + ': ' + (d.nombre || 'sin escenario'), 58))}</text>
${kpi(60, d.reduccionPct !== null ? num(d.reduccionPct) + ' %' : '—', 'menos riesgo en la jornada', '#2f8f63')}
${kpi(435, d.atrasoH !== null ? num(d.atrasoH) + ' h' : '—', 'de atraso estimado', '#e4ad3a')}
${kpi(810, String(d.totalAlertas), 'alertas de la jornada', '#d9534a')}
<text x="60" y="380" font-size="20" font-weight="700" fill="#33505f">Riesgo y atraso por escenario</text>${filas}
<text x="60" y="${H - 22}" font-size="14" fill="#7a8b95">Estimación por simulación Monte Carlo · ${esc(d.fecha)}${d.esEjemplo ? ' · datos de ejemplo' : ''}</text></svg>`;
}
