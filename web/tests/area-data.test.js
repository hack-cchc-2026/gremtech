import test from 'node:test';
import assert from 'node:assert/strict';
import { areaHour, areaZones, areaRisk, areaHazardName } from '../src/areaData.js';

test('conserva la hora local del evento y rechaza horas inválidas', () => {
  assert.equal(areaHour('2026-12-19T11:50:00.000-03:00'), 11);
  assert.equal(areaHour('2026-12-19T28:10:00Z'), null);
  assert.equal(areaHour(null), null);
});
test('asocia solo la celda de la hora observada y conserva zonas sin datos', () => {
  const rows = areaZones({ ts:'2026-12-19T11:50:00-03:00', zonas:[{ zona:'Z-C', personas:4 }] },
    [{ id:'Z-A', nombre:'Excavación' }, { id:'Z-C', nombre:'Acopio' }],
    [{ zona:'Z-C', hora:10, indice:9 }, { zona:'Z-C', hora:11, indice:2 }]);
  assert.equal(rows[0].observation, null);
  assert.equal(rows[1].cell.indice, 2);
  assert.equal(areaRisk(rows[1].cell.indice), 'Medio');
});
test('no inventa mediciones ni peligros', () => {
  assert.equal(areaRisk(undefined), 'Sin medición');
  assert.equal(areaHazardName({ codigo:'material_desordenado' }), 'material desordenado');
  assert.equal(areaHazardName(null), 'Peligro sin detalle');
});
