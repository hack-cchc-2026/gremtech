export const garments = ['casco', 'chaleco', 'guantes', 'lentes', 'calzado'];

export function eppRows(person, criteria) {
  const role = typeof person?.rol === 'string' ? person.rol : null;
  const required = role && Object.hasOwn(criteria.por_rol || {}, role)
    ? criteria.por_rol[role] : criteria.sin_rol || [];
  return garments.map(key => {
    const value = person?.epp && Object.hasOwn(person.epp, key) ? person.epp[key]
      : (key === 'casco' || key === 'chaleco') ? person?.[key] : null;
    return { key, required: required.includes(key),
      state: value === true ? 'detected' : value === false ? 'missing' : 'unknown' };
  });
}

// Requisitos por rol que entrega la API. Devuelve null si la respuesta no tiene la forma del contrato.
export function criteriosEpp(r) {
  const lista = v => Array.isArray(v) && v.every(x => typeof x === 'string');
  const roles = r?.por_rol;
  if (!roles || typeof roles !== 'object' || Array.isArray(roles) || !lista(r.sin_rol) || !Object.values(roles).every(lista)) return null;
  return r;
}

// Una fila por persona para la tabla: sus elementos, cuántos requeridos parecen faltar y si cumple todo lo visible.
export function filasPersonas(people, criteria, trabajadores = []) {
  return (Array.isArray(people) ? people : []).filter(p => p && typeof p === 'object').map((person, i) => {
    const rows = eppRows(person, criteria);
    const faltan = rows.filter(r => r.required && r.state === 'missing').length;
    const sinVer = rows.filter(r => r.required && r.state === 'unknown').length;
    const alias = person.trabajador ? trabajadores.find(w => w.id === person.trabajador)?.alias : null;
    return { id: person.track ?? 'p' + i, numero: i + 1, rol: typeof person.rol === 'string' ? person.rol : null,
      trabajador: person.trabajador || null, alias, rows, faltan, sinVer, estado: faltan ? 'falta' : sinVer ? 'revisar' : 'ok' };
  });
}
