import test from 'node:test';
import assert from 'node:assert/strict';
import { appendAgentMessage } from '../src/agentData.js';

const msg = { tipo: 'agente', id: 'M-1', texto: 'Solicito inspección' };
test('rechaza mensajes ajenos o sin contenido', () => {
  const existing = [msg];
  assert.equal(appendAgentMessage(existing, { tipo: 'alerta' }), existing);
  assert.equal(appendAgentMessage(existing, { ...msg, texto: '' }), existing);
});
test('actualiza por id y limita el historial', () => {
  const existing = Array.from({ length: 100 }, (_, i) => ({ ...msg, id: 'M-' + i }));
  const updated = appendAgentMessage(existing, { ...msg, texto: 'Actualizado' });
  assert.equal(updated.length, 100);
  assert.equal(updated[0].texto, 'Actualizado');
  assert.equal(updated.filter(m => m.id === msg.id).length, 1);
  assert.equal(appendAgentMessage(existing, { ...msg, id: 'M-nuevo' }).length, 100);
});
