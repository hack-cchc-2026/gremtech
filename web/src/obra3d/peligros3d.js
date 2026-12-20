// Áreas de peligro dibujadas en la escena 3D. Cada una representa un factor del motor (`aportes` de la celda)
// dentro de una zona del plan. El lugar y la forma son ilustrativos; si el factor está activo o no sale del motor.
// forma: 'rect' (centro [x, z], tam [ancho, fondo], rot en radianes), 'circulo' (centro, radio) o 'borde' (rect sin relleno).
// y: altura del piso donde está. `sigue: 'gancho'`: el área se mueve bajo la carga de la grúa.
import { EDIFICIO } from './zonas3d.js';

const yTecho = EDIFICIO.pisos * EDIFICIO.altoPiso;
const [ex, ez] = EDIFICIO.centro;

export const peligros3d = [
  { id: 'izaje', factor: 'maquina_carga', zona: 'Z-B', nombre: 'Carga suspendida de la grúa',
    detalle: 'Bajo el gancho de la grúa torre mientras iza moldajes.', forma: 'circulo', centro: [40, -15], radio: 3.2, y: 0.08, sigue: 'gancho' },
  { id: 'transito', factor: 'maquina_carga', zona: 'Z-A', nombre: 'Tránsito de camiones',
    detalle: 'Ruta del camión tolva entre el portón y la excavadora.', forma: 'rect', centro: [-30.8, 22], tam: [4.6, 20], rot: 0.07, y: 0.07 },
  { id: 'excavadora', factor: 'cercania', zona: 'Z-A', nombre: 'Radio de giro de la excavadora',
    detalle: 'Nadie debe entrar al círculo de giro de la máquina.', forma: 'circulo', centro: [-22.5, 10], radio: 5.6, y: 0.09 },
  { id: 'zanja', factor: 'altura', zona: 'Z-A', nombre: 'Borde de excavación',
    detalle: 'Caída a distinto nivel en los taludes.', forma: 'borde', centro: [-17, 9], tam: [15.6, 11.4], y: 0.75 },
  { id: 'andamio', factor: 'altura', zona: 'Z-B', nombre: 'Andamio en fachada',
    detalle: 'Trabajo en altura en el andamio de la fachada sur.', forma: 'rect', centro: [ex, ez + EDIFICIO.fondo / 2 + 1.75], tam: [EDIFICIO.ancho + 1, 2.6], y: 0.08 },
  { id: 'borde-losa', factor: 'altura', zona: 'Z-D', nombre: 'Borde de losa sin baranda',
    detalle: 'Borde este de la losa de techo, abierto mientras se hormigona.', forma: 'rect', centro: [ex + EDIFICIO.ancho / 2 - 0.8, ez], tam: [1.6, EDIFICIO.fondo], y: yTecho + 0.2 },
  { id: 'horquilla', factor: 'cercania', zona: 'Z-C', nombre: 'Circulación de grúa horquilla',
    detalle: 'Pasillo por donde va y vuelve la grúa horquilla.', forma: 'rect', centro: [-26, -18], tam: [3.6, 11], y: 0.07 },
  { id: 'material', factor: 'desorden', zona: 'Z-C', nombre: 'Material en el paso',
    detalle: 'Tablas y bloques sueltos sobre la ruta de circulación.', forma: 'rect', centro: [-9, -12.5], tam: [4.4, 3.4], y: 0.07 }
];

// Estado de cada área a la hora elegida, según la celda del motor de su zona.
// activo: el factor aporta riesgo (aporte > 0). sinMedicion: no hay celda o no trae aportes.
export function estadoPeligros(celdas, hora, lista = peligros3d) {
  return lista.map(p => {
    const celda = (celdas || []).find(c => c && c.zona === p.zona && c.hora === hora) || null;
    const aportes = celda && celda.aportes && typeof celda.aportes === 'object' ? celda.aportes : null;
    const valor = aportes ? aportes[p.factor] : undefined;
    const aporte = Number.isFinite(valor) && valor > 0 ? valor : 0;
    return { ...p, activo: aporte > 0, aporte, sinMedicion: !aportes };
  });
}

// Factores de la celda que se ven en la escena (para decir dónde mirar) y los que no tienen un lugar dibujado.
export function peligrosDeZona(estado, zona) {
  return estado.filter(p => p.zona === zona);
}
