import test from 'node:test';
import assert from 'node:assert/strict';
import { ubicarZonas, zonasPorId, lugaresLibres, camaras } from '../src/obra3d/zonas3d.js';

test('ubica las zonas del plan por su id', () => {
  const [a, b] = ubicarZonas([{ id: 'Z-A', name: 'Excavación' }, { id: 'Z-B', name: 'Estructura piso 3' }]);
  assert.equal(a.pos, zonasPorId['Z-A']);
  assert.equal(b.pos, zonasPorId['Z-B']);
  assert.equal(a.name, 'Excavación');
});

test('si el id no calza, usa el nombre y no repite un lugar ya tomado', () => {
  const [x, y] = ubicarZonas([{ id: 'Z-9', name: 'Losa de techo' }, { id: 'Z-8', name: 'Otra losa' }]);
  assert.equal(x.pos, zonasPorId['Z-D']);
  assert.notEqual(y.pos, zonasPorId['Z-D']);
  assert.deepEqual(y.pos.centro, lugaresLibres[0]);
});

test('una zona desconocida va a un lugar libre y sin zonas no hay nada que ubicar', () => {
  const [z] = ubicarZonas([{ id: 'Z-X', name: 'Oficina' }]);
  assert.equal(z.pos.tipo, 'otra');
  assert.deepEqual(ubicarZonas([]), []);
  assert.deepEqual(ubicarZonas(null), []);
});

test('hay vista general libre y tres cámaras fijas de vigilancia', () => {
  assert.deepEqual(camaras.map(c => c.id), ['general', 'acceso', 'acopio', 'estructura']);
  assert.deepEqual(camaras.map(c => Boolean(c.fija)), [false, true, true, true]);
});
