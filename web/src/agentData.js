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
