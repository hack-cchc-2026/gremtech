import test from 'node:test';
import assert from 'node:assert/strict';
import { criteriosEpp, eppRows } from '../src/eppData.js';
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
test('solo acepta requisitos con la forma del contrato', () => {
  assert.equal(criteriosEpp(criteria), criteria);
  for (const malo of [null, [], {}, { por_rol: { soldador: 'casco' }, sin_rol: [] }, { por_rol: {} }]) assert.equal(criteriosEpp(malo), null);
});

test('filas por persona: cuenta lo requerido que falta y usa el alias registrado', async () => {
  const { filasPersonas } = await import('../src/eppData.js');
  const criteria = { sin_rol: ['casco', 'chaleco'], por_rol: { soldador: ['casco', 'chaleco', 'guantes'] } };
  const filas = filasPersonas([
    { track: 3, trabajador: 'W-002', rol: 'soldador', casco: true, chaleco: true, epp: { guantes: false } },
    { track: 9, casco: false, chaleco: null }
  ], criteria, [{ id: 'W-002', alias: 'Peter Parker' }]);
  assert.deepEqual(filas.map(f => [f.id, f.alias, f.faltan, f.sinVer, f.estado]), [[3, 'Peter Parker', 1, 0, 'falta'], [9, null, 1, 1, 'falta']]);
  assert.equal(filasPersonas([{ casco: true, chaleco: true }], criteria)[0].estado, 'ok');
  assert.equal(filasPersonas([{ casco: true }], criteria)[0].estado, 'revisar');
});
