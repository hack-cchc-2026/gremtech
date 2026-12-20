import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { alertasPorTipo, haceCuanto, nombrePeligro, palabrasDeteccion, peligrosVistos, resumenEpp, ultimasAlertas, zonaActual } from '../src/camaraVivo.js';
import { personajeLibre, PERSONAJES } from '../src/personajes.js';

const obs = JSON.parse(readFileSync(new URL('../../docs/ejemplos/observacion.json', import.meta.url), 'utf8'));

test('palabras clave de la detección actual', () => {
  const ahora = 1_000_000;
  const p = palabrasDeteccion(obs, ahora - 1000, ahora).map(x => x.texto);
  assert.deepEqual(p.slice(0, 4), ['2 personas', '1 sin casco', '1 sin chaleco', 'Silla en el paso']);
  assert.ok(p.includes('Escalera'));
  assert.ok(p.length <= 5);
  assert.deepEqual(palabrasDeteccion(obs, ahora - 9000, ahora), [], 'una observación vieja no se muestra');
  assert.deepEqual(palabrasDeteccion(null, ahora, ahora), []);
  const limpia = { personas: [{ casco: true, chaleco: true }], peligros: [] };
  assert.deepEqual(palabrasDeteccion(limpia, ahora, ahora).map(x => x.texto), ['1 persona', 'EPP completo']);
});

test('peligros sin repetir, con quién está cerca y nombres de QR', () => {
  const p = peligrosVistos(obs);
  assert.deepEqual(p.map(x => x.clave).sort(), ['escalera', 'silla']);
  assert.equal(p.find(x => x.clave === 'escalera').cerca, 1);
  assert.equal(nombrePeligro('PELIGRO:CARGA'), 'Carga suspendida');
  assert.equal(nombrePeligro('MAQ:GRUA'), 'Grúa');
  assert.equal(nombrePeligro('MAQ:BOMBA_HORMIGON'), 'Maquinaria');
});

test('zona, últimas alertas, conteos y EPP', () => {
  assert.deepEqual(zonaActual(obs, [{ id: 'Z-B', nombre: 'Estructura piso 3' }]), { id: 'Z-B', nombre: 'Estructura piso 3' });
  assert.equal(zonaActual({}, []), null);
  const alerts = [{ id: 'A1', ts: '2026-12-19T10:00:00Z', codigo: 'SIN_CASCO' }, { id: 'A2', ts: '2026-12-19T10:05:00Z', codigo: 'SIN_CASCO' },
    { id: 'A3', ts: '2026-12-19T09:00:00Z', codigo: 'ZONA_RESTRINGIDA' }, { id: 'A4', ts: '2026-12-19T10:06:00Z', codigo: 'EPP_FALTANTE' }];
  assert.deepEqual(ultimasAlertas(alerts).map(a => a.id), ['A4', 'A2', 'A1']);
  assert.deepEqual(alertasPorTipo(alerts)[0], { codigo: 'SIN_CASCO', nombre: 'Sin casco', veces: 2 });
  assert.equal(haceCuanto('2026-12-19T10:00:00Z', Date.parse('2026-12-19T10:00:42Z')), 'hace 42 s');
  assert.match(haceCuanto('2026-12-19T11:00:00Z', Date.parse('2026-12-19T01:00:00Z')), /^\d{2}:\d{2}$/, 'hora simulada futura: muestra la hora');
  assert.deepEqual(resumenEpp(obs).casco, { con: 1, sin: 1 });
});

test('personaje libre: no repite a alguien ya registrado', () => {
  const registrados = PERSONAJES.slice(1).map(p => ({ alias: p.alias.toUpperCase() }));
  assert.equal(personajeLibre(registrados, () => 0.99).alias, PERSONAJES[0].alias);
  assert.ok(PERSONAJES.some(p => p.alias === personajeLibre([], () => 0.5).alias));
});
