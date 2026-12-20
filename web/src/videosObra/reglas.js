// Reglas de «Videos de obra»: clips reales de construcción con la detección ya calculada, para mostrar cómo se vería
// la app en una obra real. Las cajas vienen de correr YOLO-World (mismo modelo que la visión) sobre cada clip
// a 8 cuadros por segundo (`detecciones/*.json`, coordenadas 0–1). Las reglas de abajo son una versión simple de las
// de la visión y el agente de área: sirven para la demo, no reemplazan al módulo de visión.
export const MAQUINAS = ['excavadora', 'camion', 'grua'];
// Máquinas que se mueven a ras de suelo: las que cuentan para «cerca de personas» (la grúa trabaja en altura).
const MOVILES = new Set(['excavadora', 'camion']);
export const ALTO_MIN_EPP = 0.2;   // bajo el 20 % del alto del cuadro no se juzga el EPP (misma regla que la visión)
export const DISTANCIA_CERCA = 0.06; // separación máxima entre persona y máquina, en fracción del ancho
export const AGLOMERACION = 5;
const RETENER_MAQUINA_S = 1.5;     // una máquina vista hace poco sigue ahí: el detector parpadea con máquinas grandes

const caja = ([clase, x, y, w, h, conf]) => ({ clase, x, y, w, h, conf });

// Cuadro con detección más cercano (sin pasarse) al tiempo `t` del video.
export function indiceEn(datos, t) {
  const c = datos?.cuadros || [];
  let lo = 0, hi = c.length - 1, r = -1;
  while (lo <= hi) { const m = (lo + hi) >> 1; if (c[m].t <= t + 1e-6) { r = m; lo = m + 1; } else hi = m - 1; }
  return r;
}

// Detecciones vigentes en `t`: las del cuadro, más máquinas vistas en el último segundo y medio.
export function deteccionesEn(datos, t) {
  const i = indiceEn(datos, t);
  if (i < 0) return [];
  const c = datos.cuadros;
  const actuales = c[i].d.map(caja);
  if (actuales.some(d => MAQUINAS.includes(d.clase))) return actuales;
  for (let j = i - 1; j >= 0 && t - c[j].t <= RETENER_MAQUINA_S; j--) {
    const maquinas = c[j].d.map(caja).filter(d => MAQUINAS.includes(d.clase));
    if (maquinas.length) return [...actuales, ...maquinas];
  }
  return actuales;
}

const centro = d => [d.x + d.w / 2, d.y + d.h / 2];
const dentro = (p, x0, x1, y0, y1) => p[0] >= x0 && p[0] <= x1 && p[1] >= y0 && p[1] <= y1;
function separacion(a, b) {
  const dx = Math.max(0, Math.max(a.x, b.x) - Math.min(a.x + a.w, b.x + b.w));
  const dy = Math.max(0, Math.max(a.y, b.y) - Math.min(a.y + a.h, b.y + b.h));
  return Math.hypot(dx, dy);
}

// Qué dice cada regla sobre un cuadro. Cada persona: { caja, detalle, casco, chaleco, cercaDe }.
export function evaluar(detecciones) {
  const cascos = detecciones.filter(d => d.clase === 'casco');
  const chalecos = detecciones.filter(d => d.clase === 'chaleco');
  const maquinas = detecciones.filter(d => MAQUINAS.includes(d.clase));
  const personas = detecciones.filter(d => d.clase === 'persona').map(p => {
    const detalle = p.h >= ALTO_MIN_EPP;
    const casco = cascos.some(c => dentro(centro(c), p.x, p.x + p.w, p.y - 0.1 * p.h, p.y + 0.3 * p.h));
    const chaleco = chalecos.some(c => dentro(centro(c), p.x, p.x + p.w, p.y + 0.15 * p.h, p.y + 0.8 * p.h));
    const cerca = maquinas.find(m => MOVILES.has(m.clase) && separacion(p, m) <= DISTANCIA_CERCA);
    return { caja: p, detalle, casco: detalle ? casco : null, chaleco: detalle ? chaleco : null, cercaDe: cerca?.clase || null };
  });
  const conteo = Object.fromEntries(MAQUINAS.map(k => [k, maquinas.filter(m => m.clase === k).length]).filter(([, n]) => n));
  return { personas, maquinas: conteo, sinDetalle: personas.filter(p => !p.detalle).length };
}

// Hallazgos de un cuadro, con el código que usaría la app.
export function hallazgos(ev) {
  const h = [];
  const cerca = ev.personas.filter(p => p.cercaDe);
  if (cerca.length) h.push({ codigo: 'MAQUINARIA_CERCA', severidad: 'alta', n: cerca.length, maquina: cerca[0].cercaDe });
  const sinCasco = ev.personas.filter(p => p.casco === false).length;
  if (sinCasco) h.push({ codigo: 'SIN_CASCO', severidad: 'alta', n: sinCasco });
  const sinChaleco = ev.personas.filter(p => p.chaleco === false).length;
  if (sinChaleco) h.push({ codigo: 'SIN_CHALECO', severidad: 'media', n: sinChaleco });
  if (ev.personas.length >= AGLOMERACION) h.push({ codigo: 'AGLOMERACION', severidad: 'media', n: ev.personas.length });
  if (ev.sinDetalle) h.push({ codigo: 'SIN_DETALLE', severidad: 'baja', n: ev.sinDetalle });
  return h;
}

// Una alerta se emite si el hallazgo aparece en al menos `minimo` de los últimos `ventana` cuadros, y no se repite
// antes de `enfriamiento` segundos (como la visión: evita alertas por un cuadro suelto).
export function alertasDe(datos, { ventana = 8, minimo = 6, enfriamiento = 10 } = {}) {
  const c = datos?.cuadros || [];
  const historial = [], ultima = {}, alertas = [];
  for (const cuadro of c) {
    const h = hallazgos(evaluar(deteccionesEn(datos, cuadro.t)));
    historial.push(new Map(h.map(x => [x.codigo, x])));
    if (historial.length > ventana) historial.shift();
    for (const x of h) {
      const veces = historial.filter(m => m.has(x.codigo)).length;
      if (veces < minimo || cuadro.t - (ultima[x.codigo] ?? -Infinity) < enfriamiento) continue;
      ultima[x.codigo] = cuadro.t;
      alertas.push({ t: cuadro.t, ...x });
    }
  }
  return alertas;
}

const plural = (n, uno, varios) => n + ' ' + (n === 1 ? uno : varios);
const nombreMaquina = { excavadora: 'excavadora', camion: 'camión', grua: 'grúa' };

export function textoAlerta(a) {
  switch (a.codigo) {
    case 'MAQUINARIA_CERCA': return `${plural(a.n, 'persona', 'personas')} a menos de un brazo de la ${nombreMaquina[a.maquina] || 'máquina'}`;
    case 'SIN_CASCO': return `${plural(a.n, 'persona', 'personas')} sin casco visible`;
    case 'SIN_CHALECO': return `${plural(a.n, 'persona', 'personas')} sin chaleco reflectante`;
    case 'AGLOMERACION': return `Aglomeración: ${a.n} personas en la misma zona`;
    case 'SIN_DETALLE': return `${plural(a.n, 'persona lejana', 'personas lejanas')}: no se distingue el EPP`;
    default: return a.codigo;
  }
}

// Lo que haría el agente de área con cada alerta (no hace falta aprobación para pedir una inspección).
export function accionAgente(a, zona) {
  const donde = zona ? 'la zona ' + zona : 'el acceso';
  if (a.codigo === 'MAQUINARIA_CERCA' || a.codigo === 'AGLOMERACION' || a.codigo === 'SIN_DETALLE') return `El agente de área pide inspeccionar ${donde}.`;
  return 'Se avisa al prevencionista y al celular del capataz.';
}

export const nombresMaquina = nombreMaquina;
