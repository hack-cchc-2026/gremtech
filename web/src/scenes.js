import { useEffect, useState } from 'react';
import { isScene, validImpact } from './scene-data';
import { api } from './backend';

// El contrato de escenas sigue en revisión. Activar solo con un backend v1.3.
export const scenesEnabled = import.meta.env.VITE_SCENES_ENABLED === 'true';

/** @typedef {{codigo: string, confianza: number, caja: number[]}} Hazard */
/** @typedef {{id: string, zona: string, ts: string, estado: string, peligros: Hazard[], alerta_id?: string}} SceneSummary */
/** @typedef {SceneSummary & {fondo_jpg: string, ancho: number, alto: number, ilustrativa?: boolean}} Scene */

export async function loadScene(id, signal) {
  const scene = await api('/escenas/' + encodeURIComponent(id), { signal });
  if (!isScene(scene)) throw new Error('La escena no contiene una imagen JPEG válida.');
  return scene;
}

export async function loadImpact(id, signal) {
  const data = await api('/escenas/' + encodeURIComponent(id) + '/impacto', { signal });
  if (!validImpact(data)) return null;
  return data;
}

export function useDailyScenes(fecha) {
  const [result, setResult] = useState({ state: 'disabled', items: [] });
  useEffect(() => {
    if (!scenesEnabled || !fecha) { setResult({ state: 'disabled', items: [] }); return; }
    const controller = new AbortController();
    setResult({ state: 'loading', items: [] });
    api('/escenas?fecha=' + encodeURIComponent(fecha), { signal: controller.signal })
      .then(items => {
        if (!Array.isArray(items)) throw new Error('Formato de escenas inválido');
        if (!controller.signal.aborted) setResult({ state: 'ready', items: items.filter(s => s && typeof s.zona === 'string') });
      })
      .catch(() => { if (!controller.signal.aborted) setResult({ state: 'error', items: [] }); });
    return () => controller.abort();
  }, [fecha]);
  return result;
}
