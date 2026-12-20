import React, { useEffect, useMemo, useRef, useState } from 'react';
import { EyeOff, Film, Pause, Play, ScanSearch, TriangleAlert, Video } from 'lucide-react';
import { Estado } from '../Guia';
import { clips } from './clips';
import { accionAgente, alertasDe, deteccionesEn, evaluar, nombresMaquina, textoAlerta } from './reglas';
import '../obra3d/obra-3d.css';
import './videos-obra.css';

// Otra forma de ver «Obra desde arriba»: clips reales de obra que se reproducen como cámaras en vivo, con los recuadros,
// la censura y las alertas que mostraría la app. La detección está precalculada (ver reglas.js); el video no va al repo.
const BASE = (import.meta.env?.VITE_VIDEOS_OBRA_URL || '/videos-obra').replace(/\/$/, '');
const dos = n => String(n).padStart(2, '0');
const reloj = d => `${dos(d.getDate())}-${dos(d.getMonth() + 1)}-${d.getFullYear()} ${dos(d.getHours())}:${dos(d.getMinutes())}:${dos(d.getSeconds())}`;
const horaCorta = d => `${dos(d.getHours())}:${dos(d.getMinutes())}:${dos(d.getSeconds())}`;
const COLOR = { persona: '#2fb36b', alerta: '#e5483b', casco: '#f4c430', chaleco: '#ff8a1f', excavadora: '#3aa0ff', camion: '#3aa0ff', grua: '#3aa0ff' };
const MAX_FEED = 6;

export default function VideosObra({ onLive }) {
  const [clipId, setClipId] = useState(clips[1].id);
  const clip = clips.find(c => c.id === clipId);
  const video = useRef(null), lienzo = useRef(null), mini = useRef(null);
  const [reducido] = useState(() => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches);
  const [pausado, setPausado] = useState(reducido);
  const [recuadros, setRecuadros] = useState(true);
  const [error, setError] = useState(false);
  const [ahora, setAhora] = useState(() => new Date());
  const [cuadro, setCuadro] = useState(() => evaluar([]));
  const [feed, setFeed] = useState([]);
  const alertas = useMemo(() => alertasDe(clip.datos), [clip]);
  const vistas = useRef({ t: 0, hechas: new Set() });
  const verRecuadros = useRef(recuadros);
  verRecuadros.current = recuadros;

  useEffect(() => { const t = setInterval(() => setAhora(new Date()), 1000); return () => clearInterval(t); }, []);
  useEffect(() => { setError(false); vistas.current = { t: 0, hechas: new Set() }; setCuadro(evaluar([])); }, [clipId]);
  useEffect(() => {
    const v = video.current;
    if (!v || error) return;
    if (pausado) v.pause(); else v.play().catch(() => setPausado(true));
  }, [pausado, clipId, error]);

  // Dibuja recuadros y censura sobre el video en cada cuadro, y emite las alertas al pasar por su tiempo.
  useEffect(() => {
    const v = video.current, c = lienzo.current;
    if (!v || !c || error) return;
    let vivo = true, pedido = 0;
    const ctx = c.getContext('2d');
    if (!mini.current) mini.current = document.createElement('canvas');
    const pintar = () => {
      if (!vivo) return;
      const ancho = c.clientWidth, alto = c.clientHeight, dpr = Math.min(2, window.devicePixelRatio || 1);
      if (c.width !== Math.round(ancho * dpr) || c.height !== Math.round(alto * dpr)) { c.width = Math.round(ancho * dpr); c.height = Math.round(alto * dpr); }
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, ancho, alto);
      const t = v.currentTime || 0;
      const det = deteccionesEn(clip.datos, t);
      const ev = evaluar(det);
      if (v.readyState >= 2) censurar(ctx, v, mini.current, ev.personas, ancho, alto);
      if (verRecuadros.current) dibujar(ctx, det, ev, ancho, alto);
      emitir(t);
      setCuadro(prev => igual(prev, ev) ? prev : ev);
      pedido = v.requestVideoFrameCallback ? v.requestVideoFrameCallback(pintar) : requestAnimationFrame(pintar);
    };
    const emitir = t => {
      const estado = vistas.current;
      if (t + 0.5 < estado.t) estado.hechas = new Set(); // el clip volvió a empezar
      estado.t = t;
      const nuevas = alertas.filter(a => a.t <= t && !estado.hechas.has(a.t + a.codigo));
      if (!nuevas.length) return;
      nuevas.forEach(a => estado.hechas.add(a.t + a.codigo));
      const hora = new Date();
      setFeed(f => [...nuevas.map(a => ({ id: clip.id + hora.getTime() + a.codigo + Math.random(), camara: clip.etiqueta, zona: clip.zona,
        texto: textoAlerta(a), accion: accionAgente(a, clip.zona), severidad: a.severidad, hora })), ...f].slice(0, MAX_FEED));
    };
    pintar();
    return () => { vivo = false; v.cancelVideoFrameCallback ? v.cancelVideoFrameCallback(pedido) : cancelAnimationFrame(pedido); };
  }, [clip, alertas, error]);

  const conCasco = cuadro.personas.filter(p => p.casco === true).length;
  const conChaleco = cuadro.personas.filter(p => p.chaleco === true).length;
  const juzgables = cuadro.personas.filter(p => p.detalle).length;
  const cerca = cuadro.personas.filter(p => p.cercaDe).length;
  const maquinas = Object.entries(cuadro.maquinas);

  return <div className="vobra">
    <div className="obra3dbarra">
      <div className="obra3dcamaras" role="group" aria-label="Cámaras con video real">
        {clips.map(c => <button key={c.id} type="button" aria-pressed={c.id === clipId} onClick={() => setClipId(c.id)}><Video size={15} aria-hidden="true"/>{c.etiqueta}</button>)}
      </div>
      <div className="obra3dacciones">
        <button type="button" className="vobraboton" aria-pressed={recuadros} onClick={() => setRecuadros(r => !r)}><ScanSearch size={15} aria-hidden="true"/>Recuadros</button>
        <button type="button" className="vobraboton" onClick={() => setPausado(p => !p)} disabled={error}>{pausado ? <Play size={15} aria-hidden="true"/> : <Pause size={15} aria-hidden="true"/>}{pausado ? 'Reproducir' : 'Pausar'}</button>
        {onLive && <button type="button" className="obra3dvivo" onClick={onLive}><span className="obra3dpunto" aria-hidden="true"/>Abrir En vivo<small>cámara real</small></button>}
      </div>
    </div>

    <div className="vobraescenario">
      <div className="vobramarco">
        {error ? <Estado tono="error" icon={Film} titulo="Este equipo no tiene el video de esta cámara">
            Copia <code>{clip.archivo}</code> en <code>web/public/videos-obra/</code> (o define <code>VITE_VIDEOS_OBRA_URL</code>). Los videos no van al repositorio.</Estado>
          : <>
            <video ref={video} key={clip.id} src={BASE + '/' + clip.archivo} muted loop playsInline preload="auto" autoPlay={!pausado}
              onError={() => setError(true)} aria-label={'Video de referencia de ' + clip.zonaNombre}/>
            <canvas ref={lienzo} className="vobracapa" aria-hidden="true"/>
            <div className="obra3dcctv" aria-hidden="true"/>
            <span className="vobrahud" aria-hidden="true"><i/>{pausado ? 'PAUSA' : 'REC'} · {clip.etiqueta}<time>{reloj(ahora)}</time></span>
            <span className="vobraorigen"><Film size={14} aria-hidden="true"/>Video de referencia · detección calculada sobre el clip</span>
            {cerca > 0 && <span className="vobraaviso" role="status"><TriangleAlert size={16} aria-hidden="true"/>Persona cerca de maquinaria</span>}
          </>}
      </div>
      <p className="obra3dcamaratexto"><strong>{clip.etiqueta}{clip.zona ? ' · ' + clip.zona : ''}:</strong> {clip.descripcion} Las caras se censuran siempre, porque no hay consentimiento registrado de quienes aparecen.</p>
    </div>

    <div className="obra3dpanel vobrapanel" role="region" aria-label="Lo que detecta la cámara">
      <h3>{clip.zonaNombre}{clip.zona && <small> · {clip.zona}</small>}</h3>
      <h4>En cuadro ahora</h4>
      <dl className="obra3ddatos">
        <div><dt>Personas</dt><dd>{cuadro.personas.length}</dd></div>
        <div><dt>Con casco</dt><dd>{juzgables ? `${conCasco} de ${juzgables}` : '—'}</dd></div>
        <div><dt>Con chaleco</dt><dd>{juzgables ? `${conChaleco} de ${juzgables}` : '—'}</dd></div>
        {cuadro.sinDetalle > 0 && <div><dt>Lejanas, EPP no visible</dt><dd>{cuadro.sinDetalle}</dd></div>}
        <div><dt>Maquinaria</dt><dd>{maquinas.length ? maquinas.map(([k, n]) => nombresMaquina[k] + ' (' + n + ')').join(', ') : 'No se ve'}</dd></div>
        <div><dt>Cerca de una máquina</dt><dd className={cerca ? 'vobramal' : ''}>{cerca ? cerca + (cerca === 1 ? ' persona' : ' personas') : 'Nadie'}</dd></div>
      </dl>
      <h4>Alertas de las cámaras</h4>
      {feed.length ? <ul className="obra3dalertas" aria-live="polite">{feed.map(a => <li key={a.id} className={'sev-' + a.severidad}>
          <span>{a.texto}</span><small>{a.camara}{a.zona ? ' · ' + a.zona : ''} · {horaCorta(a.hora)}</small><small className="vobraagente">{a.accion}</small></li>)}</ul>
        : <p className="obra3dnota">Aún no hay alertas. Aparecen cuando una regla se cumple durante casi un segundo seguido.</p>}
      <p className="obra3dnota vobranota"><EyeOff size={14} aria-hidden="true"/> Simulación con video real: las alertas se muestran aquí y no se guardan en el backend.</p>
    </div>
  </div>;
}

const igual = (a, b) => a.personas.length === b.personas.length && a.sinDetalle === b.sinDetalle
  && JSON.stringify(a.maquinas) === JSON.stringify(b.maquinas)
  && a.personas.every((p, i) => p.casco === b.personas[i].casco && p.chaleco === b.personas[i].chaleco && p.cercaDe === b.personas[i].cercaDe);

// Pixela la cabeza de cada persona (fallo cerrado: sin consentimiento conocido, se censura a todos).
function censurar(ctx, v, mini, personas, ancho, alto) {
  const mctx = mini.getContext('2d');
  ctx.imageSmoothingEnabled = false;
  for (const { caja: p } of personas) {
    // Cabeza: ~1/5 del alto de la persona, centrada arriba, con margen porque la detección va a 8 cuadros por segundo.
    const hPx = Math.max(p.h * alto * 0.24, 10), wPx = Math.max(Math.min(p.w * ancho * 0.75, hPx * 1.1), 10);
    const x = Math.max(0, (p.x + p.w / 2) * ancho - wPx / 2), y = Math.max(0, p.y * alto - hPx * 0.08);
    const w = Math.min(ancho - x, wPx), h = Math.min(alto - y, hPx);
    mini.width = 6; mini.height = Math.max(3, Math.round(6 * h / w));
    mctx.drawImage(v, x / ancho * v.videoWidth, y / alto * v.videoHeight, w / ancho * v.videoWidth, h / alto * v.videoHeight, 0, 0, mini.width, mini.height);
    ctx.drawImage(mini, 0, 0, mini.width, mini.height, x, y, w, h);
  }
}

function dibujar(ctx, det, ev, ancho, alto) {
  ctx.lineWidth = 2;
  ctx.font = '600 12px ui-monospace, Consolas, monospace';
  const marcar = (d, color, texto) => {
    const x = d.x * ancho, y = d.y * alto, w = d.w * ancho, h = d.h * alto;
    ctx.strokeStyle = color; ctx.strokeRect(x, y, w, h);
    const tw = ctx.measureText(texto).width + 8, ty = y > 18 ? y - 18 : y;
    if (tw > Math.max(w + 40, 60)) return; // caja chica (persona lejana): solo el recuadro, sin rótulo encima de otros
    ctx.fillStyle = color; ctx.fillRect(x - 1, ty, tw, 18);
    ctx.fillStyle = '#0b141a'; ctx.fillText(texto, x + 3, ty + 13);
  };
  det.filter(d => ['excavadora', 'camion', 'grua'].includes(d.clase)).forEach(d => marcar(d, COLOR[d.clase], nombresMaquina[d.clase]));
  ev.personas.forEach(({ caja, detalle, casco, chaleco, cercaDe }) => {
    const falta = casco === false || chaleco === false;
    const texto = cercaDe ? 'cerca de ' + nombresMaquina[cercaDe] : !detalle ? 'persona · lejos' : falta ? (casco === false ? 'sin casco' : 'sin chaleco') : 'persona · EPP ok';
    marcar(caja, cercaDe || falta ? COLOR.alerta : COLOR.persona, texto);
  });
}
