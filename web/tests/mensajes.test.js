import test from 'node:test';
import assert from 'node:assert/strict';
import { enumerar, errorAmable, estadoConexion, factoresDe, fraseIndice, nivelRiesgo, recursosFallidos } from '../src/mensajes.js';

test('distingue conectando de sin conexión', () => {
  assert.equal(estadoConexion('WebSocket conectado').clave, 'conectado');
  assert.equal(estadoConexion('Conectando').clave, 'cargando');
  assert.equal(estadoConexion('Reconectando').clave, 'sin-conexion');
});
test('nombra los recursos que fallaron sin exponer rutas', () => {
  const nombres = recursosFallidos('API 500 · /riesgo · API 500 · /plan');
  assert.deepEqual(nombres, ['el riesgo por zona', 'el plan de la obra']);
  assert.equal(enumerar(nombres), 'el riesgo por zona y el plan de la obra');
  assert.deepEqual(recursosFallidos(''), []);
});
test('los errores de la API no llegan como texto técnico', () => {
  for (const m of ['API 400 · /trabajadores', 'API 409 · /trabajadores', 'API 502 · /escenas/E-1/impacto', 'Failed to fetch', 'x is not iterable']) {
    assert.doesNotMatch(errorAmable(m), /API|fetch|iterable|\//);
  }
  assert.notEqual(errorAmable('API 409 · /x'), errorAmable('API 500 · /x'));
});
test('respeta los umbrales del índice y no inventa un nivel sin dato', () => {
  assert.deepEqual([0, 1.49, 1.5, 2.99, 3].map(nivelRiesgo), ['bajo', 'bajo', 'medio', 'medio', 'alto']);
  assert.equal(nivelRiesgo(undefined), null);
});
test('explica el índice respecto de la referencia', () => {
  assert.equal(fraseIndice({ indice: 12.34, hora: 11, personas: 6 }), '12,3 veces el riesgo de referencia.');
  assert.match(fraseIndice({ indice: 0, hora: 13, personas: 0 }), /colación/);
  assert.match(fraseIndice({ indice: 0, hora: 11, personas: 0 }), /Sin personas/);
  assert.match(fraseIndice(undefined), /no hay una medición/);
});
test('ordena los factores informados y conserva los desconocidos', () => {
  assert.deepEqual(factoresDe({ aportes: { calor: .1, altura: .3, nuevo_factor: .2, fatiga: 0 } }).map(f => f.nombre),
    ['Trabajo en altura', 'nuevo factor', 'Calor']);
  assert.deepEqual(factoresDe(undefined), []);
});
