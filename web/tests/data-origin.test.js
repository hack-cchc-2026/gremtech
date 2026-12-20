import test from 'node:test';
import assert from 'node:assert/strict';
import { originLabel, streamOriginLabel } from '../src/dataOrigin.js';
test('distingue la marca de ejemplo de un origen desconocido', () => {
  assert.equal(originLabel(true), 'Datos de ejemplo');
  assert.equal(originLabel(undefined), 'Origen de ejemplo no informado');
  assert.notEqual(originLabel(false), originLabel(undefined));
});
test('la URL por sí sola no determina el origen del video', () => {
  assert.match(streamOriginLabel('example'), /video de ejemplo/);
  assert.match(streamOriginLabel('unknown'), /no informado/);
});

test('un video real grabado se declara como tal, no como cámara en vivo', () => {
  assert.equal(streamOriginLabel('recorded'), 'Fuente declarada · video real de obra, grabado');
});
