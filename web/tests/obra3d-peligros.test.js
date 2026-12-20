import test from 'node:test';
import assert from 'node:assert/strict';
import { peligros3d, estadoPeligros, peligrosDeZona } from '../src/obra3d/peligros3d.js';
import { zonasPorId } from '../src/obra3d/zonas3d.js';
import { factores } from '../src/mensajes.js';

test('cada área de peligro usa un factor del motor y una zona del plan', () => {
  assert.ok(peligros3d.length >= 8);
  assert.equal(new Set(peligros3d.map(p => p.id)).size, peligros3d.length);
  for (const p of peligros3d) {
    assert.ok(factores[p.factor], `${p.id}: factor ${p.factor} sin nombre`);
    assert.ok(zonasPorId[p.zona], `${p.id}: zona ${p.zona} desconocida`);
  }
});

test('un área se activa solo si el motor dice que su factor aporta a esa hora', () => {
  const celdas = [
    { zona: 'Z-B', hora: 11, aportes: { altura: 0.28, maquina_carga: 0.23 } },
    { zona: 'Z-A', hora: 11, aportes: {} },
    { zona: 'Z-C', hora: 11, aportes: { desorden: 0, cercania: 'mucho' } }
  ];
  const e = Object.fromEntries(estadoPeligros(celdas, 11).map(p => [p.id, p]));
  assert.equal(e.izaje.activo, true);
  assert.equal(e.izaje.aporte, 0.23);
  assert.equal(e.andamio.activo, true);
  assert.equal(e.excavadora.activo, false);
  assert.equal(e.excavadora.sinMedicion, false);
  assert.equal(e.material.activo, false);
  assert.equal(e.horquilla.activo, false);
  assert.equal(e['borde-losa'].sinMedicion, true);
});

test('otra hora o sin celdas: nada se activa', () => {
  const celdas = [{ zona: 'Z-B', hora: 11, aportes: { altura: 0.3 } }];
  assert.ok(estadoPeligros(celdas, 10).every(p => !p.activo && p.sinMedicion));
  assert.ok(estadoPeligros(null, 11).every(p => !p.activo));
});

test('filtra las áreas de una zona', () => {
  const e = estadoPeligros([], 11);
  assert.deepEqual(peligrosDeZona(e, 'Z-C').map(p => p.id), ['horquilla', 'material']);
  assert.deepEqual(peligrosDeZona(e, 'Z-X'), []);
});
