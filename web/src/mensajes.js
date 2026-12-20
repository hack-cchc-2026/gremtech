// Textos en lenguaje sencillo para estados, errores y códigos del contrato. Sin React para poder probarlos.

export function estadoConexion(status) {
  if (status === 'WebSocket conectado') return { clave: 'conectado', titulo: 'Conectado',
    texto: 'Los avisos nuevos de la obra aparecen solos, sin recargar la página.' };
  if (status === 'Reconectando') return { clave: 'sin-conexion', titulo: 'Sin conexión',
    texto: 'No hay comunicación con el sistema de la obra. Volvemos a intentarlo automáticamente cada pocos segundos. Lo que ves puede no estar al día.' };
  return { clave: 'cargando', titulo: 'Conectando', texto: 'Estamos cargando la información de la obra.' };
}

const recursos = [['/riesgo', 'el riesgo por zona'], ['/alertas', 'las alertas'], ['/trabajadores', 'los trabajadores'],
  ['/plan', 'el plan de la obra'], ['/recomendaciones', 'las recomendaciones'],
  ['/agentes/conversacion', 'los mensajes anteriores de los agentes'], ['/eventos/area', 'la última vista desde arriba'], ['/epp/por-rol', 'los elementos de protección por rol']];

// Traduce el error agregado de useBackend («API 500 · /riesgo · API 500 · /plan») a nombres que se entienden.
export function recursosFallidos(error) {
  return recursos.filter(([ruta]) => String(error || '').includes(ruta)).map(([, nombre]) => nombre);
}

export function enumerar(lista) {
  return lista.length < 2 ? lista.join('') : lista.slice(0, -1).join(', ') + ' y ' + lista.at(-1);
}

export function errorAmable(mensaje) {
  const m = String(mensaje || '');
  const codigo = Number(m.match(/API (\d{3})/)?.[1]);
  if (codigo === 400) return 'El sistema no aceptó los datos. Revisa lo que escribiste e inténtalo de nuevo.';
  if (codigo === 401 || codigo === 403) return 'No tienes permiso para hacer esto en la empresa activa.';
  if (codigo === 404) return 'No encontramos esa información. Puede que ya no esté disponible.';
  if (codigo === 409) return 'Esos datos coinciden con un registro que ya existe o con un estado que no permite el cambio.';
  if (codigo >= 500) return 'El sistema de la obra no respondió. Espera un momento e inténtalo de nuevo.';
  if (/failed to fetch|networkerror|load failed/i.test(m)) return 'No hay conexión con el sistema de la obra. Revisa la red e inténtalo otra vez.';
  if (m === 'La empresa activa cambió.') return 'Cambiaste de empresa mientras se enviaba. Repite la acción si todavía corresponde.';
  if (m === 'Primero genera una recomendación') return 'Primero genera una recomendación y luego decide.';
  return 'No pudimos completar la acción. Inténtalo de nuevo.';
}

// Significado de cada código de alerta según docs/contrato.md, sección 2.
export const significadoAlerta = {
  EPP_FALTANTE: 'La cámara vio que a una persona le falta un elemento de protección exigido para su rol.',
  PELIGRO_EN_PASO: 'Hay una silla o una escalera en la zona, sin una persona cerca.',
  PERSONA_NO_IDENTIFICADA: 'Se vio a una persona sin código QR o con un código que no está registrado.',
  SIN_CONSENTIMIENTO: 'La persona está registrada, pero no tiene un consentimiento vigente. Sigue censurada en el video.',
  SIN_CASCO: 'La cámara vio a una persona sin casco.',
  SIN_CHALECO: 'La cámara vio a una persona sin chaleco.',
  CERCA_DE_PELIGRO: 'Una persona está cerca de un objeto que representa un peligro.',
  ZONA_SOBRE_CAPACIDAD: 'Hay más personas que las previstas para la zona.',
  ZONA_RESTRINGIDA: 'Alguien sin un rol permitido entró a una zona restringida.',
  MATERIAL_DESORDENADO: 'Hay materiales desordenados en el paso.',
  RIESGO_ALTO_PROXIMA_HORA: 'Se estima un riesgo alto para la próxima hora.',
  ZONA_SIN_REVISAR: 'La zona todavía no ha sido revisada.'
};

export const estadoRecomendacion = { borrador: 'Por revisar', aprobada: 'Aprobada', rechazada: 'Rechazada' };

export const nivelRiesgo = n => !Number.isFinite(n) ? null : n >= 3 ? 'alto' : n >= 1.5 ? 'medio' : 'bajo';

// Frase que acompaña al índice. La referencia (índice 1) son 5 personas trabajando sin factores adicionales.
export function fraseIndice(celda) {
  if (!Number.isFinite(celda?.indice)) return 'Aún no hay una medición para esta hora.';
  if (celda.indice === 0) return celda.hora === 13 ? 'Hora de colación: sin riesgo de trabajo estimado.'
    : celda.personas === 0 ? 'Sin personas previstas a esta hora.' : 'Sin riesgo estimado a esta hora.';
  const n = celda.indice.toLocaleString('es-CL', { maximumFractionDigits: 1 });
  if (celda.indice >= 1.05) return n + ' veces el riesgo de referencia.';
  return celda.indice > .95 ? 'Similar al riesgo de referencia.' : 'Por debajo del riesgo de referencia.';
}

export const factores = {
  altura: ['Trabajo en altura', 'Revisar accesos y protección contra caídas.'],
  maquina_carga: ['Maquinaria o cargas', 'Revisar la separación entre personas y cargas.'],
  cercania: ['Cercanía a peligros', 'Revisar las distancias de seguridad.'],
  no_identificada: ['Persona sin identificar', 'Verificar el registro y el QR.'],
  sin_epp: ['Falta de casco o chaleco', 'Verificar los elementos de protección.'],
  hacinamiento: ['Exceso de personas', 'Revisar la capacidad y circulación de la zona.'],
  desorden: ['Material en el paso', 'Despejar las rutas de circulación.'],
  calor: ['Calor', 'Revisar las condiciones térmicas y las pausas.'],
  fatiga: ['Fatiga', 'Revisar la jornada y los descansos.']
};

export const factoresDe = celda => Object.entries(celda?.aportes || {})
  .filter(([, valor]) => Number.isFinite(valor) && valor > 0)
  .sort((a, b) => b[1] - a[1])
  .map(([clave, valor]) => {
    const [nombre, consejo] = factores[clave] || [clave.replaceAll('_', ' '), 'Revisar este factor en terreno.'];
    return { clave, nombre, consejo, valor };
  });
