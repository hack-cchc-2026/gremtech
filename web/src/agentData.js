export const agentActions = {
  observa: 'Observación',
  pide_inspeccion: 'Solicita inspección',
  acusa: 'Confirma recepción',
  hallazgo: 'Hallazgo',
  recomienda: 'Recomendación',
  aprobada: 'Aprobada',
  rechazada: 'Rechazada'
};

export const agentNames = { area: 'Agente de área', terreno: 'Agente de terreno', persona: 'Persona' };

// Solo aceptar mensajes del contrato que puedan mostrarse sin inferir contenido.
export function appendAgentMessage(messages = [], message) {
  if (message?.tipo !== 'agente' || typeof message.id !== 'string' || !message.id ||
      typeof message.texto !== 'string' || !message.texto.trim()) return messages;
  return [message, ...messages.filter(m => m.id !== message.id)].slice(0, 100);
}

// Une lo guardado con lo que ya llegó en vivo, sin repetir mensajes y del más nuevo al más antiguo.
export function unirMensajes(actuales = [], guardados) {
  if (!Array.isArray(guardados)) return actuales;
  const vistos = new Set(actuales.map(m => m.id));
  const nuevos = guardados.filter(m => {
    if (!appendAgentMessage([], m).length || vistos.has(m.id)) return false;
    vistos.add(m.id); return true;
  });
  const hora = m => Date.parse(m.ts) || 0;
  return [...actuales, ...nuevos].sort((a, b) => hora(b) - hora(a)).slice(0, 100);
}
