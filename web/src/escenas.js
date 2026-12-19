import { useCallback, useEffect, useState } from 'react';
import { api } from './backend';

// Contrato v1.3, sección 4b. Las cifras de `impacto` las calcula el motor: aquí no se inventa nada.
export const getEscena = id => api('/escenas/' + encodeURIComponent(id));
export const getImpacto = id => api('/escenas/' + encodeURIComponent(id) + '/impacto');
export const patchEscena = (id, estado, motivo) => api('/escenas/' + encodeURIComponent(id), {
  method: 'PATCH', body: JSON.stringify({ estado, motivo: motivo || null })
});

// Escenas del día para el reporte. Se vuelve a pedir cuando llega una alerta con `escena_id` (por WS) o se cambia un estado.
export function useEscenas(active, fecha, alerts = []) {
  const [escenas, setEscenas] = useState([]);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  const marca = alerts.filter(a => a.escena_id).map(a => a.id + ':' + a.escena_id + ':' + (a.falso_positivo ? 1 : 0)).join('|');
  useEffect(() => {
    if (!active) { setEscenas([]); setError(''); return; }
    let disposed = false;
    api('/escenas' + (fecha ? '?fecha=' + encodeURIComponent(fecha) : ''))
      .then(r => { if (!disposed) { setEscenas(r); setError(''); } })
      .catch(e => { if (!disposed) setError(e.message); });
    return () => { disposed = true; };
  }, [active, fecha, marca, version]);
  const reload = useCallback(() => setVersion(v => v + 1), []);
  return { escenas, error, reload };
}

// Una alerta de cercanía no trae `escena_id`: se le asocia la escena más próxima de su zona (±10 min).
const CODIGOS_CON_ESCENA = ['PELIGRO_EN_PASO', 'CERCA_DE_PELIGRO'];
const VENTANA_ESCENA_MS = 10 * 60 * 1000;
export function escenaDeAlerta(alert, escenas = []) {
  if (alert.escena_id) return alert.escena_id;
  if (!CODIGOS_CON_ESCENA.includes(alert.codigo) || !alert.ts) return null;
  const t = Date.parse(alert.ts);
  let mejor = null, distancia = Infinity;
  for (const e of escenas) {
    if (e.zona !== alert.zona || e.estado === 'falso_positivo') continue;
    const d = Math.abs(Date.parse(e.ts) - t);
    if (d <= VENTANA_ESCENA_MS && d < distancia) { mejor = e.id; distancia = d; }
  }
  return mejor;
}

export const ESTADOS = { abierta: 'Abierta', despejada: 'Despejada', falso_positivo: 'Falso positivo' };
export const OBJETOS = { silla: 'Silla', escalera: 'Escalera' };
export const nombrePeligros = e => [...new Set((e.peligros || []).map(p => OBJETOS[p.codigo] || p.codigo))].join(' y ') || '—';

// Escenas por zona: recurrencia, de más a menos. Es un conteo de lo registrado, sin cifras de riesgo.
export function rankingPorZona(escenas) {
  const zonas = new Map();
  escenas.forEach(e => {
    const z = zonas.get(e.zona) || { zona: e.zona, total: 0, abiertas: 0, silla: 0, escalera: 0 };
    z.total += 1;
    if (e.estado === 'abierta') z.abiertas += 1;
    new Set((e.peligros || []).map(p => p.codigo)).forEach(c => { if (c in z) z[c] += 1; });
    zonas.set(e.zona, z);
  });
  return [...zonas.values()].sort((a, b) => b.total - a.total || a.zona.localeCompare(b.zona));
}

// CSV para Excel en español (separador `;` y BOM). Solo campos propios del sistema: no incluye textos libres.
export function escenasCsv(escenas) {
  const celda = v => '"' + String(v ?? '').replaceAll('"', '""') + '"';
  const filas = [['id', 'fecha_hora', 'zona', 'hora_bloque', 'peligros', 'estado', 'alerta_id', 'es_ejemplo']]
    .concat(escenas.map(e => [e.id, e.ts, e.zona, e.hora, nombrePeligros(e), ESTADOS[e.estado] || e.estado, e.alerta_id, e.es_ejemplo ? 'sí' : 'no']));
  return '\ufeff' + filas.map(f => f.map(celda).join(';')).join('\r\n');
}

export function descargarCsv(nombre, contenido) {
  const url = URL.createObjectURL(new Blob([contenido], { type: 'text/csv;charset=utf-8' }));
  const a = document.createElement('a');
  a.href = url; a.download = nombre; document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
