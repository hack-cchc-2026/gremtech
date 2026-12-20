export function estadoMetrica(metrica) {
  if (!Number.isFinite(metrica?.valor)) return 'sin-medir';
  const objetivo = metrica.objetivo;
  if (!objetivo || !Number.isFinite(objetivo.valor)) return 'registrada';
  if (objetivo.operador === 'menor') return metrica.valor < objetivo.valor ? 'cumple' : 'fuera';
  if (objetivo.operador === 'al_menos') return metrica.valor >= objetivo.valor ? 'cumple' : 'fuera';
  return 'registrada';
}

export function valorMetrica(metrica) {
  if (estadoMetrica(metrica) === 'sin-medir') return 'Sin medir';
  const valor = metrica.valor.toLocaleString('es-CL', { maximumFractionDigits: 6 });
  return (metrica.aproximado ? '≈ ' : '') + valor + (metrica.unidad ? ' ' + metrica.unidad : '');
}

export function fechaMetrica(fecha) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(fecha || '')) return 'Fecha no registrada';
  const date = new Date(fecha + 'T12:00:00Z');
  return Number.isNaN(date.getTime()) ? 'Fecha no registrada' : date.toLocaleDateString('es-CL', { timeZone: 'UTC' });
}
