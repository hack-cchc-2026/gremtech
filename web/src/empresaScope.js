let current = null;
let controller = new AbortController();
let generation = 0;

export function validEmpresas(value) {
  if (!Array.isArray(value)) throw new Error('La API de empresas no devolvió una lista válida.');
  const seen = new Set();
  return value.filter(e => {
    if (!e || typeof e.id !== 'string' || !/^[a-zA-Z0-9_-]{1,64}$/.test(e.id) ||
        typeof e.nombre !== 'string' || !e.nombre.trim() || seen.has(e.id)) return false;
    seen.add(e.id); return true;
  }).map(({ id, nombre }) => ({ id, nombre }));
}

export function setEmpresaActual(id) {
  if (id === current) return;
  controller.abort();
  controller = new AbortController();
  current = id;
  generation += 1;
}
export const getEmpresaActual = () => current;

// La empresa elegida se recuerda en este navegador para no volver a elegirla al recargar.
// Solo el id; se usa únicamente si sigue en la lista que entrega la API.
const CLAVE_EMPRESA = 'gremtech.empresa';
function almacen(storage) {
  try { return storage === undefined ? globalThis.localStorage : storage; } catch { return null; }
}
export function empresaRecordada(empresas, storage) {
  try {
    const id = almacen(storage)?.getItem(CLAVE_EMPRESA);
    return Array.isArray(empresas) && empresas.some(e => e.id === id) ? id : null;
  } catch { return null; }
}
export function recordarEmpresa(id, storage) {
  try { almacen(storage)?.setItem(CLAVE_EMPRESA, id); } catch { /* sin almacenamiento: se vuelve a elegir */ }
}
export const captureEmpresa = () => ({ id: current, generation, signal: controller.signal });
export const scopeIsCurrent = scope => scope.generation === generation;
export function empresaHeaders(id = current) { return id ? { 'X-Empresa': id } : {}; }
export function companySocketPath(id = current) {
  const params = new URLSearchParams({ cliente: 'web' });
  if (id) params.set('empresa', id);
  return '/ws/obra?' + params.toString();
}
export function cameraAllowed(id, binding) { return id ? Boolean(binding && id === binding) : !binding; }
