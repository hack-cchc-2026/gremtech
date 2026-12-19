# Simulación de peligro y reporte diario

Base local: `integracion` (2f01fe8). Rama de trabajo: `codex/frontend-integracion-local`.

## Datos disponibles

- v1.2: el panel conserva sus rutas y operaciones. Los mensajes WebSocket `riesgo` aportan celdas `antes` y `despues` de la misma zona y hora. El delta es después menos antes. Se conserva en memoria el último cambio recibido por celda.
- v1.3: el visor y el listado de escenas usan las rutas propuestas `GET /api/escenas`, `GET /api/escenas/{id}` y `GET /api/escenas/{id}/impacto`. Están desactivados por defecto. El impacto compara con peligro y sin peligro usando los índices del motor.
- El visor recibe `fondo_jpg` del servicio de escenas, según el contrato propuesto para imágenes censuradas. Nunca solicita el cuadro original. El maniquí es una ilustración proyectada en perspectiva, sin identificación ni predicción de lesiones.
- El reporte cuenta alertas recibidas en la fecha del plan. Las escenas se cuentan desde la respuesta del servicio. El historial de alertas depende de los datos cargados por la aplicación.

## Prueba local

Desde `web` ejecutar `npm ci`, `npm run dev` y abrir la URL indicada por Vite. El proxy usa `GREMTECH_BACKEND_URL` o `http://127.0.0.1:8080`. Para habilitar escenas una vez disponible el servicio, crear `web/.env.local` con `VITE_SCENES_ENABLED=true` y reiniciar Vite.

`node --test tests/frontend-data.test.js` verifica el emparejamiento de celdas y la validación básica de escenas e impactos. `npm run build` compila la aplicación.

## Coordinación

Confirmar el contrato v1.3, el campo `escena_id`, la censura antes de entregar imágenes, permisos y retención. Verificar que `impacto` devuelva `con.indice` y `sin.indice`. Probar con eventos reales de riesgo y con escenas ausentes, inválidas y con errores HTTP. El cambio de una celda v1.2 se presenta como último cambio de la zona, sin atribuir causalidad a una alerta.
