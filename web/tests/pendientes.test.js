import test from 'node:test';
import assert from 'node:assert/strict';
import { alertasPendientes, alertasUrgentes, tareasDelDia } from '../src/pendientes.js';

const alerts = [
  { id: 'A-1', severidad: 'media' }, { id: 'A-2', severidad: 'alta' },
  { id: 'A-3', severidad: 'alta', falso_positivo: true }, { id: 'A-4', severidad: 'baja' }
];

test('las alertas pendientes excluyen las evaluadas y descartadas, y las graves van primero', () => {
  const r = alertasPendientes(alerts, { values: { 'A-4': 'bajo' } }, { values: { 'A-1': true } });
  assert.deepEqual(r.map(x => [x.alerta.id, x.sinLeer]), [['A-2', true], ['A-1', false]]);
});

test('la evaluación de la persona cambia el conteo de alertas urgentes', () => {
  assert.equal(alertasUrgentes(alerts, { values: {} }).length, 1);
  assert.equal(alertasUrgentes(alerts, { values: { 'A-2': 'bajo' } }).length, 0);
});

test('las tareas pendientes van primero y apuntan a la zona con más riesgo', () => {
  const base = { alerts: [], reviews: { values: {} }, hour: 11, connected: true, loading: false,
    zones: [{ id: 'Z-A', nombre: 'A' }, { id: 'Z-B', nombre: 'B' }],
    cells: [{ zona: 'Z-A', hora: 11, indice: 0.6 }, { zona: 'Z-B', hora: 11, indice: 4 }], workers: [{ consentimiento: false }] };
  const r = tareasDelDia(base);
  assert.deepEqual(r.filter(t => t.pendiente).map(t => t.id), ['factores', 'consentimientos']);
  assert.equal(r[0].zona, 'Z-B');
  const vacio = tareasDelDia({ ...base, cells: [], workers: [], connected: false });
  assert.equal(vacio.some(t => t.pendiente), false);
  assert.equal(vacio[0].state, 'Sin datos');
});
