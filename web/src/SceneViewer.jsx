import { latestZoneChange } from './riskData';
import React, { useEffect, useRef, useState } from 'react';
import { Pause, Play, X } from 'lucide-react';
import { loadImpact, loadScene, scenesEnabled } from './scenes';
import './scenes.css';

const format = n => n.toLocaleString('es-CL', { maximumFractionDigits: 2 });

// Project a small articulated 3D figure onto the censored scene.
function Figure({ scene, playing }) {
  const canvas = useRef(null);
  const elapsed = useRef(0);
  useEffect(() => {
    const el = canvas.current;
    const ctx = el.getContext('2d');
    if (!ctx) return;
    let frame, last = 0;
    function draw(time) {
      const w = el.clientWidth, h = el.clientHeight, dpr = Math.min(window.devicePixelRatio || 1, 2);
      if (!w || !h) { frame = requestAnimationFrame(draw); return; }
      if (el.width !== Math.round(w * dpr) || el.height !== Math.round(h * dpr)) {
        el.width = Math.round(w * dpr); el.height = Math.round(h * dpr);
      }
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, w, h);
      if (playing && last) elapsed.current = (elapsed.current + Math.min(time - last, 50)) % 4000;
      last = time;
      const t = elapsed.current / 4000;
      const box = scene.peligros?.[0]?.caja;
      const validBox = Array.isArray(box) && box.length === 4 && box.every(Number.isFinite);
      const anchorX = validBox ? ((box[0] + box[2]) / 2) / scene.ancho : 0.5;
      const anchorY = validBox ? box[3] / scene.alto : 0.84;
      const size = Math.min(h * .34, w * .23);
      const x = Math.max(size * .35, Math.min(w - size * .35, anchorX * w + (t - .5) * size * 1.5));
      const y = Math.max(size * .9, Math.min(h * .96, anchorY * h));
      const fall = Math.max(0, Math.min(1, (t - .47) / .28));
      const angle = fall * 1.3;
      const project = ([px, py, pz]) => {
        const rx = px * Math.cos(angle) - py * Math.sin(angle);
        const ry = px * Math.sin(angle) + py * Math.cos(angle);
        const scale = 3 / (3 + pz);
        return [x + rx * size * scale, y + ry * size * scale];
      };
      function limb(a, b, width, color) {
        const p = project(a), q = project(b);
        ctx.lineCap = 'round'; ctx.lineWidth = width * size; ctx.strokeStyle = color;
        ctx.beginPath(); ctx.moveTo(...p); ctx.lineTo(...q); ctx.stroke();
      }
      ctx.fillStyle = 'rgba(2,48,71,.27)';
      ctx.beginPath(); ctx.ellipse(x, y, size * .38, size * .09, 0, 0, Math.PI * 2); ctx.fill();
      const swing = Math.sin(t * Math.PI * 8) * .17 * (1 - fall);
      const hip = [0, -.46, 0], shoulder = [0, -.78, 0];
      limb(hip, [-.12 + swing, -.23, .06], .115, '#16394d');
      limb([-.12 + swing, -.23, .06], [-.16 - swing, 0, .06], .10, '#16394d');
      limb(hip, [.13 - swing, -.23, -.08], .115, '#23536b');
      limb([.13 - swing, -.23, -.08], [.17 + swing, 0, -.08], .10, '#23536b');
      limb(hip, shoulder, .23, '#f0c808');
      limb(shoulder, [-.19 - fall * .2, -.53, .09], .09, '#08799a');
      limb(shoulder, [.19 + fall * .2, -.55, -.09], .09, '#219ebc');
      const head = project([0, -.95, 0]);
      ctx.fillStyle = '#d5a480'; ctx.beginPath(); ctx.arc(...head, size * .105, 0, Math.PI * 2); ctx.fill();
      ctx.fillStyle = '#ffb703'; ctx.beginPath(); ctx.arc(head[0], head[1] - size * .045, size * .125, Math.PI, Math.PI * 2); ctx.fill();
      frame = requestAnimationFrame(draw);
    }
    frame = requestAnimationFrame(draw);
    return () => cancelAnimationFrame(frame);
  }, [scene, playing]);
  return <canvas ref={canvas} className="figurecanvas" aria-hidden="true"/>;
}

export function RiskComparison({ before, after, label = 'Último cambio registrado', labels = ['Antes', 'Después'] }) {
  if (!Number.isFinite(before?.indice) || !Number.isFinite(after?.indice)) return null;
  const delta = after.indice - before.indice;
  return <section className="riskcomparison" aria-label="Comparación de riesgo">
    <h3>{label}</h3>
    <div className="riskvalues"><div><span>{labels[0]}</span><strong>{format(before.indice)}</strong></div>
      <div><span>{labels[1]}</span><strong>{format(after.indice)}</strong></div>
      <div><span>Cambio del índice</span><strong>{delta > 0 ? '+' : ''}{format(delta)}</strong></div></div>
    <p>Índice relativo del motor · {after.zona || before.zona} {Number.isFinite(after.hora) ? '· ' + after.hora + ':00' : ''}</p>
  </section>;
}

export function SceneButton({ alert, changes = [], compact = false }) {
  const [open, setOpen] = useState(false);
  const dialog = useRef(null);
  const sceneId = alert.escena_id;
  const change = latestZoneChange(changes, alert);
  useEffect(() => {
    if (open && !dialog.current.open) dialog.current.showModal();
  }, [open]);
  if (!sceneId && !['PELIGRO_EN_PASO', 'CERCA_DE_PELIGRO', 'MATERIAL_DESORDENADO'].includes(alert.codigo)) return null;
  return <>
    <button type="button" className="scenebutton" onClick={() => setOpen(true)}>Ver simulación</button>
    {open && <dialog ref={dialog} className="scenedialog" onClose={() => setOpen(false)}
      onClick={e => { if (e.target === e.currentTarget) dialog.current.close(); }}>
      <SceneContent id={sceneId} change={change} compact={compact} close={() => dialog.current?.close()}/>
    </dialog>}
  </>;
}

function SceneContent({ id, change, close }) {
  const [state, setState] = useState({ status: 'loading' });
  const [impact, setImpact] = useState(null);
  const [playing, setPlaying] = useState(() => !window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  useEffect(() => {
    if (!scenesEnabled || !id) { setState({ status: 'unavailable' }); return; }
    const controller = new AbortController();
    loadScene(id, controller.signal).then(scene => {
      if (!controller.signal.aborted) setState({ status: 'ready', scene });
    }).catch(() => { if (!controller.signal.aborted) setState({ status: 'unavailable' }); });
    loadImpact(id, controller.signal).then(value => {
      if (!controller.signal.aborted) setImpact(value);
    }).catch(() => {});
    return () => controller.abort();
  }, [id]);
  const scene = state.scene;
  return <div className="scenecontent">
    <header className="sceneheader"><div><p>Prevención en obra</p><h2>Simulación de peligro</h2></div>
      <button type="button" className="sceneclose" onClick={close} aria-label="Cerrar simulación" autoFocus><X size={20}/></button></header>
    {state.status === 'loading' && <p role="status">Cargando escena…</p>}
    {state.status === 'unavailable' && <div className="sceneempty" role="status">
      <strong>Escena no disponible</strong><p>La simulación requiere una escena censurada del servicio de escenas. Puedes seguir revisando la alerta.</p>
    </div>}
    {scene && <>
      <div className="sceneviewport" style={{ aspectRatio: scene.ancho + ' / ' + scene.alto }}>
        <img src={'data:image/jpeg;base64,' + scene.fondo_jpg} alt="Imagen censurada de la escena del peligro" onError={() => setState({ status: 'unavailable' })}/>
        <Figure scene={scene} playing={playing}/>
      </div>
      <div className="scenecontrols"><button type="button" onClick={() => setPlaying(!playing)}>
        {playing ? <Pause size={16}/> : <Play size={16}/>} {playing ? 'Pausar' : 'Reproducir'}</button>
        <span>Reconstrucción ilustrativa</span></div>
      <p>El maniquí es virtual. La escena no predice lesiones ni probabilidades.</p>
    </>}
    {impact ? <RiskComparison before={impact.con} after={impact.sin} label="Comparación del motor" labels={['Con peligro', 'Sin peligro']}/> :
      change ? <RiskComparison before={change.before} after={change.after} label="Último cambio en la zona"/> :
        <p className="scenehint">Sin comparación de riesgo disponible para esta escena.</p>}
    {impact?.factores_criterio?.length > 0 && <p className="scenehint">El cálculo incluye factores definidos por criterio sin fuente documental.</p>}
  </div>;
}
