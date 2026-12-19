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
