import test from 'node:test';
import assert from 'node:assert/strict';
import { areaHour, areaZones, areaRisk, areaHazardName, areaGuardada, unirArea } from '../src/areaData.js';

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

const fila = (zona, hora, personas) => ({ id: 1, zona, ts: '2026-12-19T' + hora + ':00-03:00', personas, maquinaria: {}, peligros: [] });
test('arma la última vista guardada y cada zona conserva su hora', () => {
  assert.equal(areaGuardada([]), null);
  assert.equal(areaGuardada({ error: true }), null);
  const area = areaGuardada([fila('Z-A', '09:10', 2), fila('Z-B', '11:20', 5)]);
  assert.equal(area.ts, '2026-12-19T11:20:00-03:00');
  const filas = areaZones(area, [], [{ zona: 'Z-A', hora: 9, indice: 1 }, { zona: 'Z-A', hora: 11, indice: 9 }, { zona: 'Z-B', hora: 11, indice: 4 }]);
  assert.deepEqual(filas.map(f => f.cell.indice), [1, 4]);
});
test('lo que llega en vivo actualiza su zona y lo guardado no lo pisa', () => {
  const guardada = areaGuardada([fila('Z-A', '09:10', 2), fila('Z-B', '11:20', 5)]);
  const vivo = unirArea(guardada, { tipo: 'area', ts: '2026-12-19T12:00:00-03:00', zonas: [{ zona: 'Z-B', personas: 1 }] }, true);
  assert.deepEqual(vivo.zonas.map(z => [z.zona, z.personas, z.ts.slice(11, 16)]), [['Z-A', 2, '09:10'], ['Z-B', 1, '12:00']]);
  const despues = unirArea(vivo, guardada);
  assert.equal(despues.ts, vivo.ts);
  assert.equal(despues.zonas.find(z => z.zona === 'Z-B').personas, 1);
});
