export function reportFields(alert, scene, sceneId, linked, review, action) {
  const missing = Array.isArray(alert.faltantes) ? alert.faltantes.filter(v => typeof v === 'string').join(', ') : '';
  return [
    ['Alerta', alert.id || 'Sin identificador'],
    ['Zona', alert.zona || 'Sin dato'],
    ['Hora del hallazgo', alert.ts || 'Sin dato'],
    ['Rol', alert.rol || 'Sin identificar'],
    ['EPP faltante informado', missing || 'Sin dato informado'],
    ['Escena', sceneId ? sceneId + (linked ? ' · vinculada' : ' · asociación aproximada') : 'Sin escena asociada'],
    ['Estado de escena', scene?.estado || 'Sin detalle disponible'],
    ['Peligros de escena', Array.isArray(scene?.peligros) ? scene.peligros.map(p => p.codigo).filter(Boolean).join(', ') || 'Sin detalle' : 'Sin detalle disponible'],
    ['Aviso', alert.mensaje || 'Sin mensaje'],
    ['Evaluación', alert.falso_positivo ? 'Falso positivo registrado' : review ? review + ' · criterio local' : alert.severidad || 'Sin evaluación manual'],
    ['Acción registrada en este reporte', action?.trim() || 'Sin acción registrada']
  ];
}

export function reportText(fields, example, elapsed) {
  return ['Reporte de hallazgo', example === true ? 'Datos de ejemplo' : example === false ? 'Datos de alerta sin marca de ejemplo' : 'Origen de ejemplo no informado',
    ...fields.map(([label, value]) => label + ': ' + value),
    'Preparación en navegador: ' + elapsed + ' ms'].join('\n');
}
