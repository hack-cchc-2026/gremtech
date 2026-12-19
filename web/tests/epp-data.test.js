import test from 'node:test';
import assert from 'node:assert/strict';
import { eppRows } from '../src/eppData.js';
const criteria = { sin_rol: ['casco'], por_rol: { soldador: ['casco', 'guantes'] } };
test('distingue falta, detección y visibilidad desconocida', () => {
  const rows = eppRows({ rol: 'soldador', epp: { casco: true, guantes: false, lentes: null } }, criteria);
  assert.equal(rows.find(r => r.key === 'casco').state, 'detected');
  assert.deepEqual(rows.find(r => r.key === 'guantes'), { key: 'guantes', state: 'missing', required: true });
  assert.equal(rows.find(r => r.key === 'lentes').state, 'unknown');
});
test('usa base sin rol y conserva campos anteriores del contrato', () => {
  const rows = eppRows({ casco: false, chaleco: true }, criteria);
  assert.equal(rows[0].state, 'missing');
  assert.equal(rows[1].state, 'detected');
  assert.equal(rows.filter(r => r.required).length, 1);
});
