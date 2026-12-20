import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { aCsv, aJson, datosPlan, htmlInforme, svgLamina } from '../src/resumenPlan.js';

const rec = JSON.parse(readFileSync(new URL('../../docs/ejemplos/recomendacion.json', import.meta.url), 'utf8'));
const zones = [{ id: 'Z-B', nombre: 'Estructura <piso 3>' }, { id: 'Z-C', nombre: 'Acopio' }];
const cells = [{ zona: 'Z-B', hora: 10, indice: 4.2 }, { zona: 'Z-C', hora: 13, indice: 1.1 }, { zona: 'Z-B', hora: 11, indice: 2 }];
const alerts = [{ id: 'A1', codigo: 'SIN_CASCO' }, { id: 'A2', codigo: 'SIN_CASCO' }];

test('resume el plan con los números del motor, sin inventar', () => {
  const d = datosPlan({ rec, recs: [rec], cells, alerts, zones, obra: 'Edificio', fecha: '2026-12-19' });
  assert.equal(d.titulo, 'Plan recomendado');
  assert.equal(datosPlan({ rec: { ...rec, estado: 'aprobada' } }).titulo, 'Plan ajustado');
  assert.ok(Math.abs(d.riesgoAntes - 0.00269 / (1 - 0.022)) < 1e-9);
  assert.equal(d.atrasoH, 0);
  assert.deepEqual(d.zonasTop.map(z => [z.id, z.indice]), [['Z-B', 4.2], ['Z-C', 1.1]]);
  assert.deepEqual(d.horasMovidas, [{ de: 10, a: 13 }]);
  assert.deepEqual(d.escenarios.map(s => s.id), ['actual', 'E-03'], 'sin repetir el mismo escenario');
  assert.equal(d.instrucciones[0].nombreZona, 'Estructura <piso 3>');
  assert.equal(d.totalAlertas, 2);
  assert.equal(datosPlan({ rec, tareas: [{ id: 'T-DESC-FIERRO', nombre: 'Descarga de fierro' }] }).cambios[0], 'Mover «Descarga de fierro» de 10:00 a 13:00');
  const vacio = datosPlan({});
  assert.equal(vacio.riesgoAntes, null);
  assert.deepEqual(vacio.escenarios, []);
});

test('exporta CSV, JSON, informe y lámina escapando el texto', () => {
  const d = datosPlan({ rec, recs: [], cells, alerts, zones, obra: 'Edificio', fecha: '2026-12-19' });
  const csv = aCsv(d);
  assert.ok(csv.startsWith('\ufeffseccion;dato;valor'));
  assert.match(csv, /restriccion;Z-B 10:00-12:00;solo operador_maquinaria/);
  assert.equal(JSON.parse(aJson(d, rec)).recomendacion.id, 'R-0001');
  const html = htmlInforme(d);
  assert.ok(html.includes('Estructura &lt;piso 3&gt;') && !html.includes('<piso 3>'));
  const svg = svgLamina(d);
  assert.match(svg, /^<svg xmlns/);
  assert.ok(!svg.includes('<piso 3>'));
});
