export function areaHour(ts) {
  const match = typeof ts === 'string' && ts.match(/T(\d{2}):/);
  const hour = match ? Number(match[1]) : NaN;
  return Number.isInteger(hour) && hour >= 0 && hour < 24 ? hour : null;
}

export function areaRisk(index) {
  if (!Number.isFinite(index)) return 'Sin medición';
  return index >= 3 ? 'Alto' : index >= 1.5 ? 'Medio' : 'Bajo';
}

export function areaZones(observation, planZones, cells) {
  const hour = areaHour(observation?.ts);
  const observed = Array.isArray(observation?.zonas) ? observation.zonas : [];
  const ids = [...new Set([...(planZones || []).map(z => z.id), ...observed.map(z => z.zona)].filter(Boolean))];
  return ids.map(id => ({ id, name: planZones?.find(z => z.id === id)?.nombre || id,
    observation: observed.find(z => z.zona === id) || null,
    cell: hour === null ? null : cells?.find(c => c.zona === id && c.hora === hour) || null }));
}

export function areaHazardName(value) {
  const code = typeof value === 'string' ? value : value?.codigo;
  return typeof code === 'string' ? code.replaceAll('_', ' ') : 'Peligro sin detalle';
}
