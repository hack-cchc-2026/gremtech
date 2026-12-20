import test from 'node:test';
import assert from 'node:assert/strict';
import { validEmpresas, setEmpresaActual, captureEmpresa, scopeIsCurrent, empresaHeaders,
  companySocketPath, cameraAllowed } from '../src/empresaScope.js';

test('valida identificadores recibidos y elimina duplicados', () => {
  assert.deepEqual(validEmpresas([{ id: 'EMP-01', nombre: 'Prueba' }, { id: 'EMP-01', nombre: 'Duplicada' },
    { id: '../otro', nombre: 'Inválida' }]), [{ id: 'EMP-01', nombre: 'Prueba' }]);
  assert.throws(() => validEmpresas({}));
});
test('cambiar empresa invalida solicitudes y cambia REST y WS', () => {
  setEmpresaActual('EMP-01');
  const previous = captureEmpresa();
  setEmpresaActual('EMP-02');
  assert.equal(previous.signal.aborted, true);
  assert.equal(scopeIsCurrent(previous), false);
  assert.deepEqual(empresaHeaders(), { 'X-Empresa': 'EMP-02' });
  assert.equal(new URLSearchParams(companySocketPath().split('?')[1]).get('empresa'), 'EMP-02');
  setEmpresaActual(null);
  assert.deepEqual(empresaHeaders(), {});
});
test('bloquea video sin asociación a la empresa activa', () => {
  assert.equal(cameraAllowed('EMP-01', ''), false);
  assert.equal(cameraAllowed('EMP-01', 'EMP-02'), false);
  assert.equal(cameraAllowed('EMP-01', 'EMP-01'), true);
  assert.equal(cameraAllowed(null, ''), true);
});

test('recuerda la empresa elegida solo si sigue disponible', async () => {
  const { empresaRecordada, recordarEmpresa } = await import('../src/empresaScope.js');
  const datos = new Map();
  const storage = { getItem: k => datos.get(k) ?? null, setItem: (k, v) => datos.set(k, v) };
  const empresas = [{ id: 'EMP-01', nombre: 'A' }, { id: 'EMP-02', nombre: 'B' }];
  assert.equal(empresaRecordada(empresas, storage), null);
  recordarEmpresa('EMP-02', storage);
  assert.equal(empresaRecordada(empresas, storage), 'EMP-02');
  assert.equal(empresaRecordada([{ id: 'EMP-01', nombre: 'A' }], storage), null);
  const roto = { getItem() { throw new Error('bloqueado'); }, setItem() { throw new Error('bloqueado'); } };
  assert.equal(empresaRecordada(empresas, roto), null);
  assert.doesNotThrow(() => recordarEmpresa('EMP-01', roto));
  assert.equal(empresaRecordada(empresas, null), null);
});
