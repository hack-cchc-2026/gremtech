import test from 'node:test';
import assert from 'node:assert/strict';
import { estadoMetrica, valorMetrica, fechaMetrica } from '../src/metricas.js';
import { readFileSync } from 'node:fs';

const datos = JSON.parse(readFileSync(new URL('../src/metricas.json', import.meta.url), 'utf8'));
test('las métricas tienen categorías, responsables y métodos', () => {
  const categorias = new Set(datos.categorias.map(c => c.id));
  assert.equal(new Set(datos.metricas.map(m => m.id)).size, datos.metricas.length);
  for (const m of datos.metricas) {
    assert.ok(categorias.has(m.categoria));
    assert.ok(m.meta && m.metodo && m.responsable && m.fuente);
    if (m.fecha !== null) assert.match(m.fecha, /^\d{4}-\d{2}-\d{2}$/);
  }
});
test('datos ausentes se muestran sin medir', () => {
  assert.equal(estadoMetrica({ valor: null, fecha: null }), 'sin-medir');
  assert.equal(valorMetrica({ valor: 0, fecha: null }), '0');
  assert.equal(fechaMetrica(null), 'Fecha no registrada');
});
test('metas numéricas respetan límites y cero válido', () => {
  const base = { fecha: '2026-12-19', objetivo: { operador: 'menor', valor: 2 } };
  assert.equal(estadoMetrica({ ...base, valor: 0 }), 'cumple');
  assert.equal(estadoMetrica({ ...base, valor: 2 }), 'fuera');
  assert.equal(estadoMetrica({ ...base, valor: 2, objetivo: { operador: 'al_menos', valor: 2 } }), 'cumple');
  assert.equal(estadoMetrica({ ...base, valor: 2, objetivo: null }), 'registrada');
});

 test('mediciones aproximadas y costos conservan precisión', () => {
  assert.equal(valorMetrica({ valor: 0.085, unidad: 's', aproximado: true }), '≈ 0,085 s');
  assert.equal(valorMetrica({ valor: 0.0075, unidad: 'USD' }), '0,0075 USD');
});
