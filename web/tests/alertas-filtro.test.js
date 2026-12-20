import test from 'node:test';
import assert from 'node:assert/strict';
import { alertasCsv, alertasHtml, alertasJson, describirFiltro, filtrarAlertas, filtroVacio, filtrosActivos, opcionesFiltro } from '../src/alertasFiltro.js';

const alerts = [
  { id: 'A-1', ts: '2026-12-19T11:00:00-03:00', codigo: 'SIN_CASCO', zona: 'Z-C', severidad: 'alta', mensaje: 'Persona sin casco en Acopio' },
  { id: 'A-2', ts: '2026-12-19T11:05:00-03:00', codigo: 'PERSONA_NO_IDENTIFICADA', zona: 'Z-B', severidad: 'media', mensaje: 'Persona no identificada' },
  { id: 'A-3', ts: '2026-12-19T10:00:00-03:00', codigo: 'ZONA_RESTRINGIDA', zona: 'Z-C', severidad: 'baja', mensaje: 'Soldador en zona "restringida"; revisar' }
];
const zones = [{ id: 'Z-C', nombre: 'Acopio y patio de maniobras' }, { id: 'Z-B', nombre: 'Estructura piso 3' }];
const reviews = { values: { 'A-2': 'descartada' } };
const vistas = { values: { 'A-1': true } };

test('busca sin importar acentos ni mayúsculas, también por nombre de zona y tipo', () => {
  const ids = f => filtrarAlertas(alerts, { ...filtroVacio, ...f }, { reviews, vistas, zones }).map(a => a.id);
  assert.deepEqual(ids({}), ['A-2', 'A-1', 'A-3'], 'de la más reciente a la más antigua');
  assert.deepEqual(ids({ texto: 'ACOPIO' }), ['A-1', 'A-3']);
  assert.deepEqual(ids({ texto: 'sin casco' }), ['A-1']);
  assert.deepEqual(ids({ texto: 'patio soldador' }), ['A-3']);
  assert.deepEqual(ids({ nivel: 'alto' }), ['A-1']);
  assert.deepEqual(ids({ nivel: 'descartada' }), ['A-2'], 'la evaluación local manda sobre la severidad');
  assert.deepEqual(ids({ zona: 'Z-C', tipo: 'ZONA_RESTRINGIDA' }), ['A-3']);
  assert.deepEqual(ids({ estado: 'nuevas' }), ['A-2', 'A-3']);
  assert.deepEqual(ids({ estado: 'revisadas' }), ['A-2']);
  assert.equal(filtrosActivos({ ...filtroVacio, texto: '  ' }), 0);
  assert.equal(filtrosActivos({ ...filtroVacio, zona: 'Z-C', nivel: 'alto' }), 2);
});

test('opciones con cantidades y descripción legible del filtro', () => {
  const op = opcionesFiltro(alerts, zones, reviews);
  assert.deepEqual(op.zonas.map(z => [z.id, z.veces]), [['Z-B', 1], ['Z-C', 2]]);
  assert.equal(op.niveles.descartada, 1);
  assert.equal(describirFiltro(filtroVacio), 'todas las alertas');
  assert.equal(describirFiltro({ ...filtroVacio, zona: 'Z-C', nivel: 'alto' }, zones), 'nivel alto, zona Acopio y patio de maniobras');
});

test('exporta lo filtrado en CSV, JSON y HTML imprimible', () => {
  const csv = alertasCsv(alerts, reviews);
  assert.ok(csv.startsWith('\ufeffid;fecha_hora;tipo'));
  assert.match(csv, /"Soldador en zona ""restringida""; revisar"/);
  assert.match(csv, /A-2;[^\r]*;Descartada;si;/);
  const json = JSON.parse(alertasJson(alerts.slice(0, 1), filtroVacio, reviews));
  assert.equal(json.total, 1);
  assert.equal(json.alertas[0].nivel, 'alto');
  const html = alertasHtml(alerts, { filtro: filtroVacio, zones, obra: 'Obra <1>', reviews });
  assert.ok(html.includes('Obra &lt;1&gt;') && html.includes('Alertas: 3'));
});
