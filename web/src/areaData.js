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
  const observed = Array.isArray(observation?.zonas) ? observation.zonas : [];
  const ids = [...new Set([...(planZones || []).map(z => z.id), ...observed.map(z => z.zona)].filter(Boolean))];
  return ids.map(id => {
    const own = observed.find(z => z.zona === id) || null;
    // Cada zona puede haberse observado a una hora distinta.
    const ts = own?.ts || observation?.ts || null, hour = areaHour(ts);
    return { id, name: planZones?.find(z => z.id === id)?.nombre || id, observation: own, ts,
      cell: hour === null ? null : cells?.find(c => c.zona === id && c.hora === hour) || null };
  });
}

export function areaHazardName(value) {
  const code = typeof value === 'string' ? value : value?.codigo;
  return typeof code === 'string' ? code.replaceAll('_', ' ') : 'Peligro sin detalle';
}

// La API guarda la última observación de cada zona por separado. Se arma la misma forma que llega en vivo.
export function areaGuardada(filas) {
  const zonas = (Array.isArray(filas) ? filas : []).filter(f => f && typeof f.zona === 'string' && f.zona && !Number.isNaN(Date.parse(f.ts)));
  if (!zonas.length) return null;
  const ultima = zonas.reduce((a, b) => Date.parse(b.ts) > Date.parse(a.ts) ? b : a);
  return { tipo: 'area', ts: ultima.ts, camara: ultima.camara, fuente: ultima.fuente, zonas };
}

// En vivo, lo que llega reemplaza a su zona. Lo guardado solo entra si es más nuevo. Las demás zonas conservan su hora.
export function unirArea(actual, nueva, enVivo = false) {
  if (!nueva) return actual;
  const conHora = a => (a?.zonas || []).map(z => ({ ...z, ts: z.ts || a.ts, camara: z.camara || a.camara }));
  const porZona = new Map(conHora(actual).map(z => [z.zona, z]));
  for (const z of conHora(nueva)) {
    const previa = porZona.get(z.zona);
    if (enVivo || !previa || Date.parse(z.ts) > Date.parse(previa.ts)) porZona.set(z.zona, z);
  }
  const base = enVivo || !actual || Date.parse(nueva.ts) > Date.parse(actual.ts) ? nueva : actual;
  return { ...base, zonas: [...porZona.values()] };
}
