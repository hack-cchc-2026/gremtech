# Conexión local de cámara censurada y gráfico

## Cámara

La sección En vivo consume MJPEG mediante un proxy local de Vite. La conexión queda desactivada hasta configurar una URL confirmada por visión. El frontend no abre la webcam ni procesa video original.

Dacier debe confirmar la URL HTTP de loopback del stream MJPEG, su tipo de contenido multipart/x-mixed-replace y que cada JPEG se produce después de censurar. Si falla la censura, el productor debe dejar de emitir. No se deben incluir QR, identificadores ni anotaciones de depuración sensibles en los cuadros.

En PowerShell, con la URL confirmada por Dacier:

```powershell
$env:GREMTECH_CENSORED_STREAM_URL = '<URL HTTP local confirmada por Dacier>'
cd C:\Users\Isi\OneDrive\Documentos\Progra\gremtech\web
npm.cmd run dev -- --host 127.0.0.1 --port 5175 --strictPort
```

Detén primero el Vite anterior con Ctrl+C si ocupa el puerto. Conserva la configuración existente de GREMTECH_BACKEND_URL. También se puede añadir la URL a web/.env.local, que está ignorado por Git. Reinicia Vite al cambiarla.

El proxy solo acepta una fuente HTTP de loopback y permite acceso a la ruta de cámara desde el propio equipo. Para una demo en otros dispositivos hace falta acordar autenticación y acceso de red. Este proxy de desarrollo no sustituye un despliegue seguro.

Estados visibles: sin configurar, conectando, en vivo, desconectada y error. Tras diez segundos sin cuadros válidos se limpia la imagen. Reintentar inicia una conexión nueva. El navegador valida el formato JPEG, la censura se garantiza en el productor.

## Riesgo y atraso

El gráfico usa escenario.riesgo y escenario.atraso_h de las recomendaciones de GET /api/recomendaciones. Cada punto representa una recomendación guardada. Las ejecuciones pueden tener condiciones diferentes. El contrato actual entrega un escenario seleccionado por recomendación. Para comparar toda la frontera de una misma ejecución se necesita que el backend exponga la respuesta de optimizar con escenarios y recomendado.

## Verificación

Desde web:

```powershell
node --test tests/*.test.js
npm.cmd run build
```
