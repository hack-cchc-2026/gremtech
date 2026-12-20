import React, { useState } from 'react';
import { Maximize2, Minimize2, Video, X } from 'lucide-react';
import CensoredCamera from './CensoredCamera';
import { FUENTES, fuentePorSeccion } from './camaraFlotante.js';
import './ventana-camara.css';

// Ventana pequeña fija: mientras la app muestra zonas, riesgo, alertas y recomendaciones,
// aquí se sigue viendo el video que se está analizando (altura o casco).
export default function VentanaCamara({ page }) {
  const [elegida, setElegida] = useState(null);
  const [grande, setGrande] = useState(false);
  const [oculta, setOculta] = useState(false);
  const configuradas = { altura: __AREA_CENSORED_STREAM_CONFIGURED__, casco: __CENSORED_STREAM_CONFIGURED__ };
  if (!configuradas.altura && !configuradas.casco) return null;
  const fuente = elegida || fuentePorSeccion(page);
  const datos = FUENTES[fuente];
  if (oculta) return <button type="button" className="ventanacamara-abrir" onClick={() => setOculta(false)}>
    <Video size={18} aria-hidden="true"/> Ver análisis en vivo</button>;
  return <aside className={'ventanacamara' + (grande ? ' grande' : '')} aria-label="Análisis en vivo">
    <div className="ventanacamara-barra">
      <div className="ventanacamara-fuentes" role="group" aria-label="Cámara">
        {Object.entries(FUENTES).map(([id, f]) => <button type="button" key={id} aria-pressed={fuente === id}
          onClick={() => setElegida(id)}>{f.titulo}</button>)}
      </div>
      <button type="button" className="ventanacamara-icono" onClick={() => setGrande(g => !g)}
        aria-label={grande ? 'Achicar la ventana' : 'Agrandar la ventana'}>
        {grande ? <Minimize2 size={16} aria-hidden="true"/> : <Maximize2 size={16} aria-hidden="true"/>}</button>
      <button type="button" className="ventanacamara-icono" onClick={() => setOculta(true)} aria-label="Ocultar la ventana">
        <X size={16} aria-hidden="true"/></button>
    </div>
    <p className="ventanacamara-detalle">{datos.detalle}</p>
    <CensoredCamera key={fuente} configured={configuradas[fuente]} streamPath={datos.ruta} label={'Análisis en vivo: ' + datos.detalle}/>
  </aside>;
}
