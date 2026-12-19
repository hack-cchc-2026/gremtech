// Única fuente de la posición visual de las zonas y de las cámaras virtuales de la escena 3D.
// El contrato de datos no trae coordenadas: estas posiciones son ilustrativas y no representan el plano real.
// Unidades en metros aproximados. x: este-oeste, z: norte-sur, y: altura.

// Medidas del edificio dibujado: las usan la escena y las zonas en altura.
export const EDIFICIO = { centro: [12, -6], ancho: 18, fondo: 12, pisos: 4, altoPiso: 3.2 };
const alturaPiso = n => n * EDIFICIO.altoPiso;

// Posición por id de zona del plan. `y` es la altura del recuadro de la zona; `marcador`, dónde va el indicador de riesgo
// (por defecto, 3 m sobre el centro).
export const zonasPorId = {
  'Z-A': { centro: [-17, 9], tam: [16, 12], y: 0.06, tipo: 'excavacion' },
  'Z-B': { centro: [12, -6], tam: [19, 13], y: alturaPiso(2) + 0.2, tipo: 'estructura', marcador: [5, alturaPiso(2) + 2.4, 2.2] },
  'Z-C': { centro: [-15, -15], tam: [16, 10], y: 0.06, tipo: 'acopio' },
  'Z-D': { centro: [12, -6], tam: [19, 13], y: alturaPiso(EDIFICIO.pisos) + 0.22, tipo: 'losa', marcador: [17, alturaPiso(EDIFICIO.pisos) + 3.2, -6] }
};

// Si el plan usa otros ids, se ubica la zona por su nombre (como el plano de riesgo).
export const tiposPorNombre = [
  ['excavacion', /excav|fundaci|zanja/i],
  ['losa', /losa|techo|cubierta/i],
  ['acopio', /acopio|patio|bodega|maniobra|material/i],
  ['estructura', /estructura|piso|muro|moldaje|obra gruesa/i]
];

// Lugares libres para zonas que no calzan por id ni por nombre: una fila al frente de la obra.
export const lugaresLibres = [[-24, 24], [-12, 24], [0, 24], [12, 24], [24, 24], [-30, 0], [30, 14], [30, -20]];
const TAM_LIBRE = [10, 7];

export function ubicarZonas(zonas) {
  const usados = new Set();
  const porTipo = Object.fromEntries(Object.values(zonasPorId).map(z => [z.tipo, z]));
  let libre = 0;
  return (zonas || []).map(zona => {
    let pos = zonasPorId[zona.id];
    if (!pos || usados.has(pos)) {
      const tipo = tiposPorNombre.find(([, patron]) => patron.test(zona.name || ''))?.[0];
      pos = tipo && !usados.has(porTipo[tipo]) ? porTipo[tipo] : null;
    }
    if (!pos) {
      const [x, z] = lugaresLibres[libre % lugaresLibres.length];
      pos = { centro: [x, z], tam: TAM_LIBRE, y: 0.06 + Math.floor(libre / lugaresLibres.length) * 0.02, tipo: 'otra' };
      libre++;
    }
    usados.add(pos);
    return { ...zona, pos };
  });
}

// Cámaras virtuales: posición, punto al que miran y texto corto de qué muestran.
export const camaras = [
  { id: 'general', etiqueta: 'Vista general', corto: 'General', pos: [42, 36, 46], mira: [-2, 3, -2],
    descripcion: 'Toda la obra simulada desde lo alto.' },
  { id: 'excavacion', etiqueta: '01 Excavación', corto: '01', pos: [-38, 13, 30], mira: [-15, 1, 6],
    descripcion: 'Excavadora y camión en la zona de maniobras.' },
  { id: 'trabajadores', etiqueta: '02 Trabajadores', corto: '02', pos: [-1, 5.5, 0], mira: [-14, 1.2, -13],
    descripcion: 'Personas circulando con casco y chaleco visibles.' },
  { id: 'estructura', etiqueta: '03 Estructura', corto: '03', pos: [38, 15, 24], mira: [9, 7, -3],
    descripcion: 'Trabajo en altura y áreas a inspeccionar en el edificio.' }
];

// Colores por nivel de riesgo, alineados con la paleta de la app.
export const coloresNivel = { alto: 0xc23a2e, medio: 0xe0a414, bajo: 0x2f8a57, sin: 0x8a9aa3 };
