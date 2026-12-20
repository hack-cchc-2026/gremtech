import test from 'node:test';
import assert from 'node:assert/strict';
import { appendAgentMessage, unirMensajes } from '../src/agentData.js';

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
test('une el historial con lo recibido en vivo, sin repetir y en orden', () => {
  const vivo = [{ ...msg, id: 'M-3', ts: '2026-12-19T12:00:00-03:00', texto: 'En vivo' }];
  const guardados = [{ ...msg, id: 'M-3', ts: '2026-12-19T12:00:00-03:00', texto: 'Guardado' }, { ...msg, id: 'M-1', ts: '2026-12-19T09:00:00-03:00' },
    { ...msg, id: 'M-2', ts: '2026-12-19T10:00:00-03:00' }, { ...msg, id: 'M-9', texto: '' }];
  const r = unirMensajes(vivo, guardados);
  assert.deepEqual(r.map(m => m.id), ['M-3', 'M-2', 'M-1']);
  assert.equal(r[0].texto, 'En vivo');
  assert.equal(unirMensajes(vivo, { error: true }), vivo);
});
