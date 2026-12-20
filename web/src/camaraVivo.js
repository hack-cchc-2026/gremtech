// Lógica pura de la pantalla de cámara en vivo: palabras de lo que se detecta, zona y últimas alertas.
// Sin React, para probarla con node --test.

export const VIGENCIA_OBS_MS = 8000;

// Nombre corto de cada peligro. Llega del detector (silla, escalera) o de un QR (PELIGRO:CARGA, MAQ:GRUA).
const PELIGROS = {
  silla: 'Silla en el paso', escalera: 'Escalera', andamio: 'Andamio', carga: 'Carga suspendida',
  caida: 'Borde con caída', desorden: 'Material en el paso', zanja: 'Zanja abierta', maquinaria: 'Maquinaria',
  grua: 'Grúa', excavadora: 'Excavadora', camion: 'Camión', retroexcavadora: 'Retroexcavadora'
};
export function claveP(codigo) {
  return String(codigo || '').replace(/^(PELIGRO|MAQ):/i, '').toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '');
}
export function nombrePeligro(codigo) {
  const clave = claveP(codigo);
  if (PELIGROS[clave]) return PELIGROS[clave];
  if (/^maq:/i.test(String(codigo))) return 'Maquinaria';
  const t = clave.replaceAll('_', ' ');
  return t ? t[0].toUpperCase() + t.slice(1) : 'Peligro';
}

// Etiqueta de dos o tres palabras por código de alerta (docs/contrato.md, sección 2).
export const etiquetaAlerta = {
  EPP_FALTANTE: 'Falta EPP', SIN_CASCO: 'Sin casco', SIN_CHALECO: 'Sin chaleco',
  PERSONA_NO_IDENTIFICADA: 'Persona sin QR', SIN_CONSENTIMIENTO: 'Sin consentimiento',
  PELIGRO_EN_PASO: 'Peligro en el paso', CERCA_DE_PELIGRO: 'Cerca de un peligro',
  ZONA_SOBRE_CAPACIDAD: 'Zona llena', ZONA_RESTRINGIDA: 'Zona restringida',
  MATERIAL_DESORDENADO: 'Material desordenado', RIESGO_ALTO_PROXIMA_HORA: 'Riesgo alto próxima hora',
  ZONA_SIN_REVISAR: 'Zona sin revisar'
};
export const nombreAlerta = a => etiquetaAlerta[a?.codigo] || String(a?.codigo || 'Alerta').replaceAll('_', ' ').toLowerCase();

export const observacionVigente = (obs, recibidaEn, ahora = Date.now()) =>
  Boolean(obs && Array.isArray(obs.personas) && recibidaEn && ahora - recibidaEn <= VIGENCIA_OBS_MS);

const plural = (n, uno, varios) => n + ' ' + (n === 1 ? uno : varios);

// Palabras clave de lo que la cámara ve ahora. tono: «ok», «alerta» o «info».
export function palabrasDeteccion(obs, recibidaEn, ahora = Date.now(), max = 5) {
  if (!observacionVigente(obs, recibidaEn, ahora)) return [];
  const personas = obs.personas.filter(p => p && typeof p === 'object');
  const palabras = [];
  palabras.push({ texto: personas.length ? plural(personas.length, 'persona', 'personas') : 'Sin personas', tono: 'info' });
  const sinCasco = personas.filter(p => p.casco === false).length;
  const sinChaleco = personas.filter(p => p.chaleco === false).length;
  const conQr = personas.filter(p => p.trabajador).length;
  if (sinCasco) palabras.push({ texto: sinCasco + ' sin casco', tono: 'alerta' });
  if (sinChaleco) palabras.push({ texto: sinChaleco + ' sin chaleco', tono: 'alerta' });
  // Los peligros van antes que lo que está bien: si no caben todas, se pierde primero lo tranquilizador.
  for (const codigo of peligrosVistos(obs).map(p => p.codigo)) palabras.push({ texto: nombrePeligro(codigo), tono: 'alerta' });
  if (conQr) palabras.push({ texto: conQr + ' con QR', tono: 'ok' });
  if (personas.length && !sinCasco && !sinChaleco) palabras.push({ texto: 'EPP completo', tono: 'ok' });
  return palabras.slice(0, max);
}

// Peligros de la observación, sin repetir: los del detector o QR y los que alguien tiene «cerca».
export function peligrosVistos(obs) {
  if (!obs) return [];
  const vistos = new Map();
  for (const p of Array.isArray(obs.peligros) ? obs.peligros : []) {
    const clave = claveP(p?.codigo);
    if (clave && !vistos.has(clave)) vistos.set(clave, { codigo: p.codigo, clave, fuente: p.fuente || 'detector', cerca: 0 });
  }
  for (const persona of Array.isArray(obs.personas) ? obs.personas : []) {
    for (const codigo of Array.isArray(persona?.cerca_de) ? persona.cerca_de : []) {
      const clave = claveP(codigo);
      if (!clave) continue;
      if (!vistos.has(clave)) vistos.set(clave, { codigo, clave, fuente: 'detector', cerca: 0 });
      vistos.get(clave).cerca += 1;
    }
  }
  return [...vistos.values()];
}

export function zonaActual(obs, zonas = []) {
  const id = obs?.zona;
  if (!id || typeof id !== 'string') return null;
  const z = zonas.find(x => x.id === id);
  return { id, nombre: z?.nombre || id };
}

const tiempo = a => { const t = Date.parse(a?.ts || a?.creada || ''); return Number.isFinite(t) ? t : 0; };
export function ultimasAlertas(alerts = [], n = 3) {
  return [...alerts].filter(a => a && a.id).sort((a, b) => tiempo(b) - tiempo(a)).slice(0, n);
}

export function haceCuanto(ts, ahora = Date.now()) {
  const t = Date.parse(ts || '');
  if (!Number.isFinite(t)) return '';
  const hora = () => { const d = new Date(t); return String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0'); };
  // Con hora simulada (EVENTOS_HORA_SIMULADA) la alerta puede quedar «en el futuro»: se muestra su hora.
  if (t - ahora > 5000) return hora();
  const s = Math.max(0, Math.round((ahora - t) / 1000));
  if (s < 60) return 'hace ' + s + ' s';
  const m = Math.round(s / 60);
  if (m < 60) return 'hace ' + m + ' min';
  return hora();
}

// Conteo de alertas por código, de la más frecuente a la menos.
export function alertasPorTipo(alerts = []) {
  const c = new Map();
  for (const a of alerts) if (a?.codigo) c.set(a.codigo, (c.get(a.codigo) || 0) + 1);
  return [...c.entries()].sort((a, b) => b[1] - a[1]).map(([codigo, veces]) => ({ codigo, nombre: etiquetaAlerta[codigo] || codigo, veces }));
}

// Elementos de protección vistos ahora: cuántas personas los llevan de las que se alcanzan a ver.
export function resumenEpp(obs) {
  const personas = Array.isArray(obs?.personas) ? obs.personas : [];
  const cuenta = campo => ({ con: personas.filter(p => p?.[campo] === true).length, sin: personas.filter(p => p?.[campo] === false).length });
  return { personas: personas.length, casco: cuenta('casco'), chaleco: cuenta('chaleco') };
}
