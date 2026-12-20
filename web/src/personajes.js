// Nombres de personajes para la demostración: así nadie escribe a mano frente al público y no se usan datos reales.
export const PERSONAJES = [
  { alias: 'Tulio Triviño', rol: 'supervisor' },
  { alias: 'Johnny Bravo', rol: 'constructor' },
  { alias: 'Pedro Picapiedra', rol: 'operador_maquinaria' },
  { alias: 'Luke Skywalker', rol: 'operador_maquinaria' },
  { alias: 'Juan Carlos Bodoque', rol: 'prevencionista' },
  { alias: 'Peter Parker', rol: 'soldador' },
  { alias: 'Walter White', rol: 'ingeniero' },
  { alias: 'Pablo Mármol', rol: 'constructor' },
  { alias: 'Homero Simpson', rol: 'prevencionista' },
  { alias: 'Bob el Constructor', rol: 'constructor' },
  { alias: 'Condorito', rol: 'constructor' },
  { alias: 'Tony Stark', rol: 'ingeniero' },
  { alias: 'Leia Organa', rol: 'supervisor' },
  { alias: 'Lara Croft', rol: 'soldador' },
  { alias: 'Marge Simpson', rol: 'supervisor' },
  { alias: 'Mario Bros', rol: 'soldador' }
];

const normal = s => String(s || '').trim().toLowerCase();

// Un personaje que todavía no está registrado. `azar` permite fijar el resultado en las pruebas.
export function personajeLibre(trabajadores = [], azar = Math.random, evitar = '') {
  const usados = new Set(trabajadores.map(w => normal(w?.alias)));
  const libres = PERSONAJES.filter(p => !usados.has(normal(p.alias)) && normal(p.alias) !== normal(evitar));
  const lista = libres.length ? libres : PERSONAJES;
  return lista[Math.floor(azar() * lista.length) % lista.length];
}
