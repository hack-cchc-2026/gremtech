import test from 'node:test';
import assert from 'node:assert/strict';
import { reportFields, reportText } from '../src/reporteData.js';
test('conserva faltantes y distingue escena aproximada y acción vacía', () => {
  const fields = reportFields({ id: 'A-1', zona: 'Z-C', rol: 'soldador', faltantes: ['guantes'] }, null, 'E-1', false, 'alto', '');
  const values = Object.fromEntries(fields);
  assert.equal(values['EPP faltante informado'], 'guantes');
  assert.match(values.Escena, /aproximada/);
  assert.equal(values['Acción registrada en este reporte'], 'Sin acción registrada');
  assert.match(reportText(fields, true, 12), /Datos de ejemplo/);
});
test('no inventa datos ausentes', () => {
  const values = Object.fromEntries(reportFields({}, null, null, false, null, 'Revisión solicitada'));
  assert.equal(values.Rol, 'Sin identificar');
  assert.equal(values.Escena, 'Sin escena asociada');
  assert.equal(values['Acción registrada en este reporte'], 'Revisión solicitada');
});
