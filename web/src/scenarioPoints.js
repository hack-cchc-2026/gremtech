// The public recommendation contract contains one selected scenario per recommendation.
export function scenarioPoints(recommendations) {
  if (!Array.isArray(recommendations)) return [];
  return recommendations.flatMap(rec => {
    const s = rec?.escenario;
    if (!rec?.id || !s || !Number.isFinite(s.riesgo) || s.riesgo < 0 || s.riesgo > 1 ||
      !Number.isFinite(s.atraso_h) || s.atraso_h < 0) return [];
    return [{ id: rec.id, scenarioId: s.id, name: s.nombre || s.id || rec.id,
      risk: s.riesgo, delay: s.atraso_h, interval: Array.isArray(s.ic95) ? s.ic95 : null,
      example: typeof rec.es_ejemplo === 'boolean' ? rec.es_ejemplo : null, date: rec.creada }];
  });
}
