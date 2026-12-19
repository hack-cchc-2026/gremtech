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
// La vista general se puede girar; las otras son cámaras fijas de vigilancia montadas en un poste (`fija`):
// no se mueven y tienen un lente más abierto (`fov`).
export const camaras = [
  { id: 'general', etiqueta: 'Vista general', corto: 'General', pos: [42, 36, 46], mira: [-2, 3, -2],
    descripcion: 'Toda la obra simulada desde lo alto. Se puede girar y acercar.' },
  { id: 'acceso', etiqueta: 'CAM 01 · Acceso', corto: '01', fija: true, fov: 56, pos: [-41, 7, 33.5], mira: [-24, 0, 27.5],
    descripcion: 'Cámara fija en el acceso: portón, vereda con peatones y entrada de camiones.' },
  { id: 'acopio', etiqueta: 'CAM 02 · Acopio', corto: '02', fija: true, fov: 56, pos: [-29.2, 7.5, -19.8], mira: [-13, 0.2, -15],
    descripcion: 'Cámara fija sobre la instalación de faena: acopio y trabajadores circulando.' },
  { id: 'estructura', etiqueta: 'CAM 03 · Estructura', corto: '03', fija: true, fov: 54, pos: [30, 10.5, 9.5], mira: [11, 6, -5],
    descripcion: 'Cámara fija frente al edificio: trabajo en altura, andamio y losa.' }
];

// Recorridos de los trabajadores virtuales [x, z] y la altura del piso por el que caminan ('suelo', 'piso3', 'techo').
export const recorridosTrabajadores = [
  { nivel: 'suelo', v: 0.05, puntos: [[-21, -15], [-11, -14], [-9, -19.5], [-20, -20]] },
  { nivel: 'suelo', v: 0.04, puntos: [[-12, -12], [-6, -16], [-12, -21], [-20, -16]], f: 0.5 },
  { nivel: 'suelo', v: 0.035, puntos: [[-24, -10], [-8, -9], [-6, -6], [-25, -7]], casco: 0xf4f6f7 },
  { nivel: 'suelo', v: 0.03, puntos: [[-6, -24], [2, -22], [3, -14], [-5, -10]] },
  { nivel: 'suelo', v: 0.03, puntos: [[-26, 2.2], [-8, 2.4], [-7.6, 1.4], [-26, 1.2]] },
  { nivel: 'suelo', v: 0.045, puntos: [[-8, 5], [-7.4, 16], [-6.6, 15], [-7.2, 4]], casco: 0xf4f6f7 },
  { nivel: 'piso3', v: 0.04, puntos: [[5, -10], [19, -10], [19, -2], [5, -2]] },
  { nivel: 'piso3', v: 0.035, puntos: [[8, -4], [16, -8], [12, -10], [6, -7]], f: 0.4 },
  { nivel: 'techo', v: 0.03, puntos: [[5, -9], [11, -9], [11, -2.5], [5, -2.5]] },
  { nivel: 'techo', v: 0.025, puntos: [[14, -10], [19.5, -9], [19.5, -3], [14, -2.5]], casco: 0xf4f6f7 },
  // Control de acceso junto al portón.
  { nivel: 'suelo', v: 0.025, puntos: [[-35, 29], [-25, 29], [-24, 24.5], [-35, 25]], f: 0.2 }
];

// Peatones: gente ajena a la obra por la vereda, fuera del cerco. Uno espera en el portón (`quieto`).
export const recorridosPeatones = [
  { v: 0.04, puntos: [[-70, 35.4], [40, 35.4], [40, 36.2], [-70, 36.2]], f: 0.08, camisa: 0x3d6fb6, pantalon: 0x2a3140, pelo: 0x2b1d14 },
  { v: 0.033, puntos: [[40, 37.4], [-70, 37.4], [-70, 36.8], [40, 36.8]], f: 0.42, camisa: 0x8e3b5a, pantalon: 0x45403a, pelo: 0x5a3a22 },
  { v: 0.045, puntos: [[-70, 35.8], [40, 35.8], [40, 37], [-70, 37]], f: 0.7, camisa: 0x5f8f4e, pantalon: 0x1f2a36, pelo: 0x141414 },
  { v: 0.028, puntos: [[40, 36.6], [-70, 36.6], [-70, 35.2], [40, 35.2]], f: 0.93, camisa: 0xd8cfc0, pantalon: 0x58616b, pelo: 0x8a6a4a },
  { quieto: [-30.6, 34.6], mira: Math.PI, camisa: 0x6b4fa0, pantalon: 0x2d2d33, pelo: 0x2b1d14 }
];

// Colores por nivel de riesgo, alineados con la paleta de la app.
export const coloresNivel = { alto: 0xc23a2e, medio: 0xe0a414, bajo: 0x2f8a57, sin: 0x8a9aa3 };
