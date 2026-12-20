import React, { useEffect, useState } from 'react';
import { RefreshCw, Video, VideoOff } from 'lucide-react';
import { JpegFrames } from './jpegFrames.js';
import './censored-camera.css';
import { streamOriginLabel } from './dataOrigin.js';
import { cameraAllowed, empresaHeaders, getEmpresaActual } from './empresaScope.js';

export default function CensoredCamera({ configured = __CENSORED_STREAM_CONFIGURED__, streamPath = '/camera-stream', label = 'Cámara censurada', children }) {
  const binding = streamPath === '/area-camera-stream' ? __AREA_CENSORED_EMPRESA__ : __CENSORED_EMPRESA__;
  const allowed = cameraAllowed(getEmpresaActual(), binding);
  const enabled = configured && allowed;
  const [attempt, retry] = useState(0);
  const [state, setState] = useState({ status: configured ? 'connecting' : 'unconfigured' });

  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    let active = true, timer, frameUrl, lastPaint = 0, timedOut = false;
    function deadline() {
      clearTimeout(timer);
      timer = setTimeout(() => { timedOut = true; controller.abort(); }, 10000);
    }
    function clearFrame() {
      if (frameUrl) URL.revokeObjectURL(frameUrl);
      frameUrl = undefined;
    }
    setState({ status: 'connecting' });
    deadline();
    async function connect() {
      try {
        const response = await fetch(streamPath, { signal: controller.signal, cache: 'no-store', headers: empresaHeaders() });
        if (!response.ok || !response.body || !/^multipart\/x-mixed-replace\b/i.test(response.headers.get('content-type') || '')) {
          throw new Error('La fuente no entregó una transmisión MJPEG válida.');
        }
        const reader = response.body.getReader();
        const frames = new JpegFrames();
        while (active) {
          const { value, done } = await reader.read();
          if (done) break;
          for (const jpeg of frames.push(value)) {
            const blob = new Blob([jpeg], { type: 'image/jpeg' });
            const bitmap = await createImageBitmap(blob);
            bitmap.close();
            if (!active) return;
            deadline();
            const now = performance.now();
            if (frameUrl && now - lastPaint < 125) continue;
            const next = URL.createObjectURL(blob);
            const previous = frameUrl;
            frameUrl = next;
            lastPaint = now;
            setState({ status: 'live', url: next });
            if (previous) URL.revokeObjectURL(previous);
          }
        }
        if (active) {
          clearFrame();
          setState({ status: 'disconnected' });
        }
      } catch (error) {
        if (active) {
          clearFrame();
          setState({ status: timedOut ? 'disconnected' : 'error' });
        }
      } finally { clearTimeout(timer); controller.abort(); }
    }
    connect();
    return () => { active = false; clearTimeout(timer); controller.abort(); clearFrame(); };
  }, [attempt, enabled, streamPath]);

  const labels = {
    unconfigured: 'Cámara no conectada',
    connecting: 'Conectando',
    live: 'En vivo',
    disconnected: 'Desconectada',
    error: 'No pudimos conectar'
  };
  const kind = streamPath === '/area-camera-stream' ? __AREA_CENSORED_STREAM_KIND__ : __CENSORED_STREAM_KIND__;
  if (configured && !allowed) return <section className="censoredcamera" aria-label={label}>
    <div className="cameraempty" role="status"><VideoOff size={34} aria-hidden="true"/><strong>Esta cámara no está asociada a la empresa activa</strong>
      <p>Para cuidar la privacidad, solo se muestra el video de la empresa elegida. Pide al equipo técnico que asocie la cámara a esta empresa.</p></div>
  </section>;
  return <section className="censoredcamera" aria-label={label}>
    <div className="camerastatus" role="status"><span data-status={state.status}>{labels[state.status]}</span></div>
    {configured && <p className="datasourcelabel">{streamOriginLabel(kind)}</p>}
    {state.status === 'live' && state.url ? <div className="cameraimagen"><img className="cameraframe" src={state.url} alt={label}/>{children}</div> :
      <div className="cameraempty">{state.status === 'connecting' ? <Video size={34} aria-hidden="true"/> : <VideoOff size={34} aria-hidden="true"/>}
        <strong>{{ connecting: 'Conectando con la cámara', unconfigured: 'La cámara todavía no está conectada',
          error: 'La cámara no responde', disconnected: 'Se cortó la transmisión' }[state.status] || 'Esperando la imagen'}</strong>
        <p>{{ connecting: 'La imagen puede tardar unos segundos.', unconfigured: 'Cuando esté disponible, verás aquí la transmisión censurada. Mientras tanto, puedes revisar las alertas.',
          error: 'Revisa que esté encendida y conectada. Luego pulsa «Reintentar».', disconnected: 'Pulsa «Reintentar» para volver a conectar.' }[state.status]}</p>
      </div>}
    {(state.status === 'error' || state.status === 'disconnected') &&
      <button className="cameraretry" type="button" onClick={() => retry(n => n + 1)}><RefreshCw size={16}/> Reintentar</button>}
  </section>;
}
