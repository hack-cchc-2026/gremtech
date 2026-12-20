import test from 'node:test';
import assert from 'node:assert/strict';
import { FUENTES, fuentePorSeccion } from '../src/camaraFlotante.js';

test('la ventana pequeña muestra la altura en las pantallas de la obra y el casco en terreno', () => {
  for (const page of ['home', 'area', 'risk', 'agents']) assert.equal(fuentePorSeccion(page), 'altura');
  for (const page of ['live', 'mobile', 'scenarios', 'workers', 'otra']) assert.equal(fuentePorSeccion(page), 'casco');
});

test('cada fuente apunta a su transmisión censurada', () => {
  assert.equal(FUENTES.altura.ruta, '/area-camera-stream');
  assert.equal(FUENTES.casco.ruta, '/camera-stream');
});
