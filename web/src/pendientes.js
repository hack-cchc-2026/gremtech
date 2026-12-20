// Qué está pendiente: alertas por evaluar y tareas del día. Sin React para poder probarlo.

export function alertLevel(alert, reviews) {
  if (alert.falso_positivo || reviews.values[alert.id] === 'descartada') return 'descartada';
  if (reviews.values[alert.id]) return reviews.values[alert.id];
  return ({ alta: 'alto', media: 'medio', baja: 'bajo' })[alert.severidad?.toLowerCase()] || 'sin dato';
}

export function consentState(worker) {
  if (worker.consentimiento) return 'Vigente';
  // El backend conserva la fecha del consentimiento al revocarlo.
  return worker.fecha_consentimiento ? 'Revocado' : 'Pendiente';
}

export const cuenta = (n, uno, varios) => n + ' ' + (n === 1 ? uno : varios);

export const alertasUrgentes = (alerts, reviews) => alerts.filter(a => alertLevel(a, reviews) === 'alto');

// Orden por severidad del sistema: no cambia mientras la persona evalúa.
const peso = a => a.falso_positivo ? 3 : ({ alta: 0, media: 1, baja: 2 })[a.severidad?.toLowerCase()] ?? 2;
export const ordenarAlertas = alerts => [...alerts].sort((a, b) => peso(a) - peso(b));

// Pendiente: nadie la evaluó ni la descartó. Sin leer: pendiente que además nunca se abrió.
export function alertasPendientes(alerts, reviews, vistas) {
  return ordenarAlertas(alerts.filter(a => !a.falso_positivo && !reviews.values[a.id]))
    .map(alerta => ({ alerta, sinLeer: !vistas.values[alerta.id] }));
}

// Tareas del día, con lo que requiere una acción primero y lo más urgente al comienzo.
export function tareasDelDia({ alerts, reviews, cells, zones, workers, hour, connected, loading }) {
  const urgentes = alertasUrgentes(alerts, reviews).length;
  const medidas = zones.map(z => ({ ...z, cell: cells.find(c => c.zona === z.id && c.hora === hour) })).filter(z => z.cell);
  const zona = medidas.sort((a, b) => b.cell.indice - a.cell.indice)[0];
  const pendientes = workers.filter(w => consentState(w) === 'Pendiente').length;
  const revocados = workers.filter(w => consentState(w) === 'Revocado').length;
  const sinDatos = loading ? 'Cargando' : 'Sin datos';
  const tareas = [
    { id: 'alertas', label: 'Atender alertas críticas', pendiente: urgentes > 0,
      detail: urgentes ? cuenta(urgentes, 'alerta', 'alertas') + ' de riesgo alto.' : connected ? 'No hay alertas de riesgo alto.' : 'Las verás al recuperar la conexión.',
      state: urgentes ? 'Crítico' : connected ? 'Sin alertas' : sinDatos },
    { id: 'factores', label: 'Consultar factores del día', pendiente: zona?.cell.indice >= 3, zona: zona?.id,
      detail: zona?.cell.indice ? `${zona.nombre} tiene el índice más alto a las ${hour}:00.` : zona ? `No hay riesgo estimado a las ${hour}:00.` : 'Todavía no hay mediciones de riesgo.',
      state: zona ? 'Disponible' : sinDatos },
    { id: 'consentimientos', label: 'Revisar consentimientos', pendiente: pendientes + revocados > 0,
      detail: !workers.length ? 'No hay personas registradas.' : pendientes + revocados ? `${cuenta(pendientes, 'pendiente', 'pendientes')} y ${cuenta(revocados, 'revocado', 'revocados')}.` : 'Todas las personas tienen consentimiento vigente.',
      state: revocados ? 'Revocado' : pendientes ? 'Pendiente' : workers.length ? 'Vigente' : sinDatos },
    { id: 'trabajadores', label: 'Validar trabajadores', pendiente: false,
      detail: workers.length ? `${cuenta(workers.length, 'persona registrada', 'personas registradas')}. Confirma sus datos.` : 'Todavía no hay personas registradas.', state: 'Revisión manual' },
    { id: 'recorrido', label: 'Recorrer las zonas', pendiente: false, detail: 'Usa el mapa para planificar el recorrido.', state: 'Revisión manual' }
  ];
  return [...tareas.filter(t => t.pendiente), ...tareas.filter(t => !t.pendiente)];
}
