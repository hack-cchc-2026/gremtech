// Regla de censura de las personas de la escena 3D simulada, igual que la del video real: fallo cerrado.
// Solo se ve sin censura un trabajador con consentimiento de monitoreo vigente. Peatones, personas sin registro
// o cualquier dato dudoso se censuran.

// persona: { tipo: 'peaton' | 'trabajador', consentimiento: true | false | undefined }
export function debeCensurar(persona) {
  return !(persona && persona.tipo === 'trabajador' && persona.consentimiento === true);
}

// Por qué se censura (o no) a una persona, en palabras cortas para la leyenda y las etiquetas.
export function motivoCensura(persona) {
  if (!debeCensurar(persona)) return 'Con consentimiento vigente';
  if (persona?.tipo === 'peaton') return 'Peatón';
  if (persona?.tipo === 'trabajador' && persona.registrado === false) return 'Sin registro';
  return 'Sin consentimiento';
}

// Patrón simulado para cuando no hay trabajadores del backend: 7 de 10 con consentimiento.
const PATRON_SIMULADO = [true, true, false, true, true, true, false, true, false, true];

// Asigna a cada trabajador virtual el consentimiento de un trabajador real (en orden) o uno simulado.
// Con trabajadores del backend, las figuras que sobran quedan «sin registro» y se censuran.
export function asignarConsentimientos(cantidad, trabajadores) {
  const reales = Array.isArray(trabajadores) ? trabajadores : [];
  const simulado = reales.length === 0;
  const personas = Array.from({ length: cantidad }, (_, i) => {
    if (simulado) return { tipo: 'trabajador', consentimiento: PATRON_SIMULADO[i % PATRON_SIMULADO.length], registrado: true };
    const w = reales[i];
    return w ? { tipo: 'trabajador', consentimiento: w.consentimiento === true, registrado: true }
      : { tipo: 'trabajador', consentimiento: undefined, registrado: false };
  });
  return { origen: simulado ? 'simulado' : 'backend', personas };
}

// Cuenta cuántas personas se ven y cuántas se censuran, por motivo.
export function resumenCensura(personas) {
  const r = { visibles: 0, censuradas: 0, peatones: 0, sinConsentimiento: 0, sinRegistro: 0 };
  for (const p of personas || []) {
    if (!debeCensurar(p)) { r.visibles++; continue; }
    r.censuradas++;
    const m = motivoCensura(p);
    if (m === 'Peatón') r.peatones++; else if (m === 'Sin registro') r.sinRegistro++; else r.sinConsentimiento++;
  }
  return r;
}
