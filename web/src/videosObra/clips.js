// Clips de «Videos de obra» y su detección precalculada (ver reglas.js).
import acceso from './detecciones/acceso.json';
import excavacion from './detecciones/excavacion.json';
import estructura from './detecciones/estructura.json';
import cenital from './detecciones/cenital.json';

// Los MP4 no van al repo (licencia de Mixkit y personas en imagen): se copian a web/public/videos-obra/
// o se sirven desde VITE_VIDEOS_OBRA_URL.
export const clips = [
  { id: 'acceso', etiqueta: 'CAM 01 · Acceso', archivo: 'obreros-conversacion-23224.mp4', zona: null, zonaNombre: 'Acceso a la faena',
    descripcion: 'Dos personas recorren la faena. Se revisa casco y chaleco de cada una.', datos: acceso },
  { id: 'excavacion', etiqueta: 'CAM 02 · Excavación', archivo: 'obreros-excavadora-26463.mp4', zona: 'Z-A', zonaNombre: 'Excavación',
    descripcion: 'Retroexcavadora trabajando con personas al lado: la regla de maquinaria cerca de personas.', datos: excavacion },
  { id: 'estructura', etiqueta: 'CAM 03 · Estructura', archivo: 'obreros-descanso-32296.mp4', zona: 'Z-B', zonaNombre: 'Estructura',
    descripcion: 'Trabajo en altura sobre moldajes. Desde lejos no se distingue el EPP y se cuenta la aglomeración.', datos: estructura },
  { id: 'cenital', etiqueta: 'CAM 04 · Vista de arriba', archivo: 'excavadora-camion-49192.mp4', zona: 'Z-A', zonaNombre: 'Excavación',
    descripcion: 'Cámara cenital: excavadora cargando un camión. Se cuentan máquinas por zona.', datos: cenital }
];

