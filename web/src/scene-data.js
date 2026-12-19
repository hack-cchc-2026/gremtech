// Only the censored JPEG delivered by the scene service is accepted.
export function isScene(value) {
  return Boolean(value && Number.isFinite(value.ancho) && value.ancho > 0 &&
    Number.isFinite(value.alto) && value.alto > 0 && typeof value.fondo_jpg === 'string' &&
    /^[A-Za-z0-9+/]+={0,2}$/.test(value.fondo_jpg) && value.fondo_jpg.startsWith('/9j/'));
}

export function validImpact(value) {
  return Boolean(Number.isFinite(value?.con?.indice) && Number.isFinite(value?.sin?.indice));
}
