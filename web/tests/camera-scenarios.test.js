import test from 'node:test';
import assert from 'node:assert/strict';
import { JpegFrames } from '../src/jpegFrames.js';
import { scenarioPoints } from '../src/scenarioPoints.js';

test('reconstruye cuadros JPEG partidos y descarta cabeceras multipart', () => {
  const parser = new JpegFrames(1024);
  assert.deepEqual(parser.push(Uint8Array.from([45, 45, 10, 255])), []);
  assert.deepEqual(parser.push(Uint8Array.from([216, 1, 2, 255])), []);
  const frames = parser.push(Uint8Array.from([217, 10, 255, 216, 3, 255, 217]));
  assert.deepEqual(frames.map(x => [...x]), [[255, 216, 1, 2, 255, 217], [255, 216, 3, 255, 217]]);
});

test('limita memoria si la fuente no termina el cuadro', () => {
  const parser = new JpegFrames(4);
  parser.push(Uint8Array.from([255, 216, 1]));
  assert.throws(() => parser.push(Uint8Array.from([2, 3])));
});

test('usa solo valores de escenario válidos recibidos', () => {
  const points = scenarioPoints([
    { id: 'R-1', escenario: { id: 'E-1', riesgo: .002, atraso_h: 1 } },
    { id: 'R-2', escenario: { riesgo: null, atraso_h: 0 } },
    { id: 'R-3', escenario: { riesgo: .2, atraso_h: -1 } }
  ]);
  assert.equal(points.length, 1);
  assert.equal(points[0].risk, .002);
  assert.equal(points[0].delay, 1);
  assert.deepEqual(scenarioPoints(null), []);
});
