import test from 'node:test';
import assert from 'node:assert/strict';
import { currentPlanPoint, scenarioPoints } from '../src/scenarioPoints.js';

test('el plan actual se deduce del riesgo recomendado y su reducción', () => {
  const [p] = scenarioPoints([{ id: 'R-1', escenario: { id: 'E-01', riesgo: .001014, atraso_h: 0, reduccion_pct: 6.1 } }]);
  const base = currentPlanPoint(p);
  assert.equal(base.delay, 0);
  assert.ok(Math.abs(base.risk - .001014 / .939) < 1e-12);
  assert.ok(base.risk > p.risk);
});

test('sin reducción válida no se dibuja un plan actual inventado', () => {
  const sin = scenarioPoints([{ id: 'R-1', escenario: { riesgo: .002, atraso_h: 1 } }])[0];
  assert.equal(currentPlanPoint(sin), null);
  for (const r of [-1, 100, 150, NaN]) {
    assert.equal(currentPlanPoint({ risk: .002, delay: 0, reduction: r }), null);
  }
  assert.equal(currentPlanPoint(undefined), null);
});
