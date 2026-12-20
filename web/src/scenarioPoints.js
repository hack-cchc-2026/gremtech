// The public recommendation contract contains one selected scenario per recommendation.
export function scenarioPoints(recommendations) {
  if (!Array.isArray(recommendations)) return [];
  return recommendations.flatMap(rec => {
    const s = rec?.escenario;
    if (!rec?.id || !s || !Number.isFinite(s.riesgo) || s.riesgo < 0 || s.riesgo > 1 ||
      !Number.isFinite(s.atraso_h) || s.atraso_h < 0) return [];
    return [{ id: rec.id, scenarioId: s.id, name: s.nombre || s.id || rec.id,
      risk: s.riesgo, delay: s.atraso_h, interval: Array.isArray(s.ic95) ? s.ic95 : null,
      reduction: Number.isFinite(s.reduccion_pct) ? s.reduccion_pct : null,
      example: typeof rec.es_ejemplo === 'boolean' ? rec.es_ejemplo : null, date: rec.creada }];
  });
}

// Riesgo del plan sin cambios, deducido de la opción recomendada: riesgo / (1 − reducción).
// Sin reducción válida (0 a 100 %, sin incluir 100) no se dibuja: no se inventa el plan actual.
export function currentPlanPoint(point) {
  const r = point?.reduction;
  if (!point || !Number.isFinite(r) || r < 0 || r >= 100 || !Number.isFinite(point.risk)) return null;
  const risk = point.risk / (1 - r / 100);
  return risk <= 1 ? { risk, delay: 0, reduction: r } : null;
}
