import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { alertasDe, deteccionesEn, evaluar, hallazgos, indiceEn } from '../src/videosObra/reglas.js';

const leer = id => JSON.parse(fs.readFileSync(new URL('../src/videosObra/detecciones/' + id + '.json', import.meta.url)));
const datos = cuadros => ({ cuadros });

test('indiceEn toma el último cuadro sin pasarse del tiempo', () => {
  const d = datos([{ t: 0, d: [] }, { t: 0.125, d: [] }, { t: 0.25, d: [] }]);
  assert.equal(indiceEn(d, -1), -1);
  assert.equal(indiceEn(d, 0.2), 1);
  assert.equal(indiceEn(d, 9), 2);
});

test('una máquina vista hace poco se mantiene aunque el detector parpadee', () => {
  const d = datos([{ t: 0, d: [['excavadora', 0.5, 0.3, 0.3, 0.4, 0.2]] }, { t: 1, d: [] }, { t: 2, d: [] }]);
  assert.equal(deteccionesEn(d, 1).length, 1);
  assert.equal(deteccionesEn(d, 2).length, 0);
});

test('persona junto a una excavadora: maquinaria cerca; la grúa en altura no cuenta', () => {
  const persona = ['persona', 0.3, 0.4, 0.05, 0.25, 0.8];
  const cerca = evaluar(deteccionesEn(datos([{ t: 0, d: [persona, ['excavadora', 0.37, 0.3, 0.3, 0.4, 0.3]] }]), 0));
  assert.equal(cerca.personas[0].cercaDe, 'excavadora');
  const grua = evaluar(deteccionesEn(datos([{ t: 0, d: [persona, ['grua', 0, 0, 1, 1, 0.5]] }]), 0));
  assert.equal(grua.personas[0].cercaDe, null);
});

test('EPP: casco en la cabeza y chaleco en el torso; persona lejana no se juzga', () => {
  const ev = evaluar([
    { clase: 'persona', x: 0.2, y: 0.2, w: 0.2, h: 0.7 }, { clase: 'casco', x: 0.25, y: 0.18, w: 0.1, h: 0.1 },
    { clase: 'persona', x: 0.6, y: 0.2, w: 0.2, h: 0.7 }, { clase: 'chaleco', x: 0.62, y: 0.4, w: 0.15, h: 0.3 },
    { clase: 'persona', x: 0.9, y: 0.5, w: 0.03, h: 0.1 }
  ]);
  assert.deepEqual(ev.personas.map(p => [p.casco, p.chaleco]), [[true, false], [false, true], [null, null]]);
  assert.deepEqual(hallazgos(ev).map(h => h.codigo), ['SIN_CASCO', 'SIN_CHALECO', 'SIN_DETALLE']);
});

test('alertas de los clips: un cuadro suelto no alerta y se respeta el enfriamiento', () => {
  const acceso = alertasDe(leer('acceso'));
  assert.ok(acceso.some(a => a.codigo === 'SIN_CHALECO'));
  assert.ok(!acceso.some(a => a.codigo === 'SIN_CASCO'), 'ambos llevan casco: un parpadeo del detector no debe alertar');
  assert.ok(alertasDe(leer('excavacion')).some(a => a.codigo === 'MAQUINARIA_CERCA'));
  assert.ok(alertasDe(leer('estructura')).some(a => a.codigo === 'AGLOMERACION'));
  for (const id of ['acceso', 'excavacion', 'estructura', 'cenital']) {
    const porCodigo = {};
    for (const a of alertasDe(leer(id))) {
      if (porCodigo[a.codigo] !== undefined) assert.ok(a.t - porCodigo[a.codigo] >= 10);
      porCodigo[a.codigo] = a.t;
    }
  }
});
