import test from 'node:test';
import assert from 'node:assert/strict';
import { debeCensurar, motivoCensura, asignarConsentimientos, resumenCensura } from '../src/obra3d/censura3d.js';

test('un peatón siempre se censura, aunque traiga consentimiento', () => {
  assert.equal(debeCensurar({ tipo: 'peaton' }), true);
  assert.equal(debeCensurar({ tipo: 'peaton', consentimiento: true }), true);
  assert.equal(motivoCensura({ tipo: 'peaton' }), 'Peatón');
});

test('un trabajador sin consentimiento vigente se censura; con consentimiento se ve', () => {
  assert.equal(debeCensurar({ tipo: 'trabajador', consentimiento: false }), true);
  assert.equal(debeCensurar({ tipo: 'trabajador', consentimiento: true }), false);
  assert.equal(motivoCensura({ tipo: 'trabajador', consentimiento: true }), 'Con consentimiento vigente');
});

test('fallo cerrado: dato dudoso o ausente se censura', () => {
  assert.equal(debeCensurar(null), true);
  assert.equal(debeCensurar({}), true);
  assert.equal(debeCensurar({ tipo: 'trabajador' }), true);
  assert.equal(debeCensurar({ tipo: 'trabajador', consentimiento: 'true' }), true);
  assert.equal(debeCensurar({ tipo: 'trabajador', consentimiento: 1 }), true);
});

test('usa el consentimiento real del backend y censura las figuras sin registro', () => {
  const { origen, personas } = asignarConsentimientos(4, [{ id: 'T1', consentimiento: true }, { id: 'T2', consentimiento: false }]);
  assert.equal(origen, 'backend');
  assert.deepEqual(personas.map(debeCensurar), [false, true, true, true]);
  assert.equal(motivoCensura(personas[2]), 'Sin registro');
});

test('sin trabajadores del backend el consentimiento es simulado y se rotula así', () => {
  const { origen, personas } = asignarConsentimientos(10, []);
  assert.equal(origen, 'simulado');
  assert.equal(personas.length, 10);
  assert.ok(personas.some(debeCensurar) && personas.some(p => !debeCensurar(p)));
  assert.equal(asignarConsentimientos(3, null).origen, 'simulado');
});

test('el resumen cuenta visibles y censuradas por motivo', () => {
  const r = resumenCensura([{ tipo: 'peaton' }, { tipo: 'trabajador', consentimiento: true }, { tipo: 'trabajador', consentimiento: false },
    { tipo: 'trabajador', registrado: false }]);
  assert.deepEqual(r, { visibles: 1, censuradas: 3, peatones: 1, sinConsentimiento: 1, sinRegistro: 1 });
});
