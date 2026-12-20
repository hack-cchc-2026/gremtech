// Descarga un texto o Blob como archivo, y abre un HTML listo para imprimir o guardar como PDF.
export function descargar(nombre, contenido, tipo) {
  const url = URL.createObjectURL(contenido instanceof Blob ? contenido : new Blob([contenido], { type: tipo }));
  const a = document.createElement('a'); a.href = url; a.download = nombre; document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1500);
}

// Si el navegador bloquea la ventana nueva, se descarga el HTML para abrirlo e imprimirlo a mano.
export function imprimirHtml(nombre, html) {
  const w = window.open('', '_blank');
  if (!w) { descargar(nombre + '.html', html, 'text/html'); return; }
  w.document.write(html); w.document.close(); w.focus(); setTimeout(() => w.print(), 350);
}
