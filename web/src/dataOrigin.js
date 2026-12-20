export function originLabel(example) {
  if (example === true) return 'Datos de ejemplo';
  if (example === false) return 'Datos sin marca de ejemplo';
  return 'Origen de ejemplo no informado';
}

export function streamOriginLabel(kind) {
  if (kind === 'example') return 'Fuente declarada · video de ejemplo';
  if (kind === 'camera') return 'Fuente declarada · cámara real';
  if (kind === 'recorded') return 'Fuente declarada · video real de obra, grabado';
  return 'Origen del video no informado';
}
