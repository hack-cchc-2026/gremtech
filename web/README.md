# App web

React (Vite), puerto 5173. Pantallas P1: En vivo, Mapa de riesgo, Escenarios, Trabajadores y consentimiento, Vista del portador.

- Mientras el backend no exista, carga los JSON de `docs/ejemplos/` (`simular_respuesta.json` para el mapa, `optimizar_respuesta.json` para escenarios, `recomendacion.json` con sus instrucciones).
- WebSocket `/ws/obra`: mensajes `alerta` (`ws_alerta.json`, `ws_alerta_restringida.json`), `riesgo` (`ws_riesgo.json`) e `instruccion` (`ws_instruccion.json`).
- Vista del portador: leer en voz alta `mensaje_voz` de cada instrucción y el `mensaje` de las alertas (Web Speech API del navegador), y confirmar con `POST /api/instrucciones/{id}/acuse`.
- Trabajadores: el formulario pide `rol` (ver contrato).

Contrato completo: `docs/contrato.md`.

## Origen del video censurado

Vite acepta `GREMTECH_CENSORED_STREAM_KIND=example` para identificar el video sintético de Dacier. Usa `camera` para declarar una cámara real. Sin esta variable la interfaz indica que el origen no está informado. Reinicia Vite después de cambiarla.

Para la cámara superior se usa `GREMTECH_AREA_CENSORED_STREAM_KIND` con los mismos valores. La declaración depende de quien configura la transmisión y no verifica su contenido.

## Selector de empresa

La app consulta `GET /api/empresas` según el contrato v1.4. Envía `X-Empresa` en REST y `empresa` en la conexión WebSocket. Si el endpoint responde 404, se muestra el modo de obra única. La lista debe provenir del backend.

Al cambiar de empresa se descartan las vistas y solicitudes anteriores. Para asociar un video local, configura `GREMTECH_CENSORED_EMPRESA` o `GREMTECH_AREA_CENSORED_EMPRESA` con el ID correspondiente y reinicia Vite. Las fuentes sin asociación se bloquean en modo multiempresa.

El backend debe autorizar las empresas de la sesión y aislar consultas, escrituras y mensajes WebSocket. La cabecera seleccionada por la app no concede permisos.
