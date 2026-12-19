import test from 'node:test';
import assert from 'node:assert/strict';
import { riskChanges, latestZoneChange } from '../src/riskData.js';
import { isScene, validImpact } from '../src/scene-data.js';

test('empareja solo celdas válidas de la misma zona y hora', () => {
  const before = [{ zona: 'Z-A', hora: 9, indice: 2 }, { zona: 'Z-B', hora: 9, indice: 3 }];
  const after = [{ zona: 'Z-A', hora: 9, indice: 1 }, { zona: 'Z-A', hora: 10, indice: 4 }];
  const changes = riskChanges(before, after, 'ts');
  assert.equal(changes.length, 1);
  assert.equal(changes[0].before.indice, 2);
  assert.equal(changes[0].after.indice, 1);
  assert.deepEqual(riskChanges(null, after), []);
});

test('no atribuye cambios de otra zona u hora a una alerta', () => {
  const changes = [{ after: { zona: 'Z-A', hora: 9, indice: 1 } }];
  assert.equal(latestZoneChange(changes, { zona: 'Z-B', ts: '2026-12-19T09:00:00-03:00' }), undefined);
  assert.equal(latestZoneChange(changes, { zona: 'Z-A', ts: '2026-12-19T10:00:00-03:00' }), undefined);
  assert.equal(latestZoneChange(changes, { zona: 'Z-A', ts: '2026-12-19T09:00:00-03:00' }), changes[0]);
});

test('rechaza escenas e impactos incompletos', () => {
  assert.equal(isScene({ ancho: 10, alto: 10, fondo_jpg: 'https://example.org/raw.jpg' }), false);
  assert.equal(isScene({ ancho: 0, alto: 10, fondo_jpg: '/9j/AA==' }), false);
  assert.equal(isScene({ ancho: 10, alto: 10, fondo_jpg: '/9j/AA==' }), true);
  assert.equal(validImpact({ con: { indice: 2 }, sin: {} }), false);
  assert.equal(validImpact({ con: { indice: 2 }, sin: { indice: 1 } }), true);
});