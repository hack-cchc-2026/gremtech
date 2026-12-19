// Pair cells from the same zone and hour in a v1.2 risk event.
export function riskChanges(before, after, ts) {
  if (!Array.isArray(before) || !Array.isArray(after)) return [];
  return after.map(cell => ({
    before: before.find(previous => previous.zona === cell.zona && previous.hora === cell.hora),
    after: cell, ts
  })).filter(change => Number.isFinite(change.before?.indice) && Number.isFinite(change.after?.indice));
}

export function latestZoneChange(changes, alert) {
  const hour = typeof alert.ts === 'string' ? Number(alert.ts.slice(11, 13)) : NaN;
  return [...changes].reverse().find(c => c.after?.zona === alert.zona &&
    (!Number.isFinite(hour) || c.after.hora === hour));
}
