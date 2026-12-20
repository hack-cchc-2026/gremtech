// Qué cámara muestra la ventana pequeña mientras la persona no elija otra: la de altura en las
// pantallas de la obra vista desde afuera (zonas, riesgo, agentes) y la del casco en las de terreno.
const ALTURA = new Set(['home', 'area', 'risk', 'agents']);
export function fuentePorSeccion(page) {
  return ALTURA.has(page) ? 'altura' : 'casco';
}
export const FUENTES = {
  altura: { ruta: '/area-camera-stream', titulo: 'Altura', detalle: 'Video de obra analizado desde arriba' },
  casco: { ruta: '/camera-stream', titulo: 'Casco', detalle: 'Cámara del portador, censurada' }
};
