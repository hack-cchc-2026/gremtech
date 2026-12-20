# App web

React (Vite), puerto 5173. Pantallas: inicio con forma de menú de videojuego (la obra y la arquitectura), Inicio, Obra desde arriba (plano de portada, escena 3D con flechas para cambiar de cámara, cámara superior y videos de obra), Agentes (chat entre Halcón y Baqueano) y Trabajadores. En vivo, Mapa de riesgo y Escenarios se abren desde la barra inferior, no desde el menú. Las métricas están dentro del Plan recomendado.

- Mientras el backend no exista, carga los JSON de `docs/ejemplos/` (`simular_respuesta.json` para el mapa, `optimizar_respuesta.json` para escenarios, `recomendacion.json` con sus instrucciones).
- WebSocket `/ws/obra`: mensajes `alerta` (`ws_alerta.json`, `ws_alerta_restringida.json`), `riesgo` (`ws_riesgo.json`) e `instruccion` (`ws_instruccion.json`).
- Instrucciones de inspección: el aviso de En vivo y de Obra desde arriba se responde en el mismo lugar (Recibida, Cumplida, No aplica) con `POST /api/instrucciones/{id}/acuse`. Ya no hay vista del portador ni lectura en voz alta.
- Trabajadores: el formulario pide `rol` (ver contrato).

Contrato completo: `docs/contrato.md`.

## Origen del video censurado

Vite acepta `GREMTECH_CENSORED_STREAM_KIND=example` para identificar el video sintético (`vision/video_falso.py`). Usa `camera` para declarar una cámara real y `recorded` para un video real de obra grabado que procesa la visión. Sin esta variable la interfaz indica que el origen no está informado. Reinicia Vite después de cambiarla.

Para la cámara superior se usa `GREMTECH_AREA_CENSORED_STREAM_KIND` con los mismos valores. La declaración depende de quien configura la transmisión y no verifica su contenido.

## Selector de empresa

La app consulta `GET /api/empresas` según el contrato v1.4. Envía `X-Empresa` en REST y `empresa` en la conexión WebSocket. Si el endpoint responde 404, se muestra el modo de obra única. La lista debe provenir del backend.

Al cambiar de empresa se descartan las vistas y solicitudes anteriores. Para asociar un video local, configura `GREMTECH_CENSORED_EMPRESA` o `GREMTECH_AREA_CENSORED_EMPRESA` con el ID correspondiente y reinicia Vite. Las fuentes sin asociación se bloquean en modo multiempresa.

El backend debe autorizar las empresas de la sesión y aislar consultas, escrituras y mensajes WebSocket. La cabecera seleccionada por la app no concede permisos.

## Navegación

- Bienvenida con dos entradas, «Entrar a la obra» y «Tutorial». Las secciones se muestran por pantallas, una idea a la vez (`src/Slides.jsx`).
- Barra inferior fija con Riesgos, Alertas, Cámara y Escenarios. Arriba a la derecha, alertas pendientes y tareas del día (`src/Accesos.jsx`, `src/pendientes.js`).
- El mapa de riesgo se dibuja como plano (`src/PlanoObra.jsx`). Es un esquema sin escala: el contrato no entrega la ubicación de las zonas.
- «Obra desde arriba» abre con una escena 3D simulada (`src/obra3d/`, Three.js con OrbitControls, sin modelos externos): vista general que se puede girar y tres cámaras fijas de vigilancia (CAM 01 Acceso, CAM 02 Acopio, CAM 03 Estructura) que no se mueven y abren en CAM 01. Las personas llevan censura simulada con la misma regla del video (`src/obra3d/censura3d.js`, fallo cerrado): peatones de la vereda siempre pixelados, trabajadores sin consentimiento vigente o sin registro pixelados y solo los que tienen consentimiento vigente se ven, con marca verde. El consentimiento sale de `GET /api/trabajadores` de la empresa activa; si no hay trabajadores, se usa uno simulado y la leyenda lo dice. El edificio, las máquinas y las personas son representación; el color de cada zona sale del motor (`GET /api/riesgo`) y las alertas de `GET /api/alertas` y el WebSocket. La posición visual de las zonas está en un solo archivo, `src/obra3d/zonas3d.js`, porque el contrato no trae coordenadas. Si el equipo va lento, la escena baja la calidad sola; se pausa cuando no se ve.
- «Videos de obra» (segunda pantalla de Obra desde arriba, o el botón «Videos de obra» de la escena 3D) muestra cuatro clips reales de construcción como si fueran cámaras en vivo (`src/videosObra/`): HUD «REC · CAM · hora», recuadros de personas, casco, chaleco y maquinaria, caras siempre pixeladas y alertas (sin chaleco, sin casco, persona cerca de maquinaria, aglomeración, personas lejanas) con lo que haría el agente de área. La detección está precalculada con YOLO-World (`scripts/detectar_videos_obra.py`, cajas en `src/videosObra/detecciones/`) y las reglas están en `src/videosObra/reglas.js`. Las alertas no se guardan en el backend. Los MP4 están en `public/videos-obra/`, ya censurados (ver su `LEEME.md`); también se pueden servir desde `VITE_VIDEOS_OBRA_URL`. Sin ellos, la pantalla lo dice.
- El agente explica cada sección y lleva a «Agentes» (`src/Agente.jsx`).
- La evaluación manual de una alerta y la marca de leída se guardan solo en el navegador.

## Cámara, alertas y plan (demo)

- **En vivo** (`src/CamaraEnVivo.jsx`, ayudas en `src/camaraVivo.js`): sobre el video, arriba a la izquierda, hasta 5 palabras de lo detectado (peligros primero), y un cartel con la zona actual que se vuelve tenue a los 3 s. Debajo, las 3 últimas alertas y la sección «Detalles» con dos paneles desplegables, «La obra» (zonas, trabajadores, QR) y «Peligros y alertas», con pictogramas animados (`src/Pictogramas.jsx`). En el celular los paneles parten cerrados.
- **Alertas** (`src/AlertasLista.jsx`, `src/alertasFiltro.js`): búsqueda sin tildes, filtros por nivel, tipo, zona y estado, de 15 en 15 («Ver más»), y exportación de lo filtrado en CSV (`;`, con BOM para Excel), JSON o PDF (impresión del navegador).
- **Plan recomendado / ajustado** (`src/PlanResumen.jsx`, `src/resumenPlan.js`): resumen a pantalla completa, una sección por pantalla, con cifras del motor y de las alertas del día; exporta PDF, lámina PNG para gerencia, CSV y JSON. Todo se arma en el navegador con los datos ya cargados, sin llamadas nuevas.
- **Elementos de protección** (`src/PanelEpp.jsx`): tabla persona × elemento (casco, chaleco, guantes, lentes y calzado) con el estado visto por la cámara (sí, falta, no se distingue), los exigidos por el rol marcados y una leyenda. Si no hay observaciones, usa el ejemplo y lo dice.
- **Trabajadores**: símbolo y pictograma por rol (`src/Roles.jsx`). El formulario de registro propone un personaje de ficción (`src/personajes.js`) y deja que el backend asigne el `W-`.

## Datos guardados (contrato v1.4)

Al conectar y al reconectar, la app consulta además:

| Ruta | Uso |
|---|---|
| `GET /api/agentes/conversacion?limit=100` | Historial de agentes. Se une con los mensajes en vivo sin repetirlos |
| `GET /api/eventos/area` | Última observación de cada zona, con su propia hora |
| `GET /api/epp/por-rol` | Elementos de protección por rol. Si falta, se usa la copia de `docs/ejemplos` |

Un backend anterior responde 404 en estas rutas y la app sigue con lo que llega por WebSocket. Los mensajes con `es_ejemplo: true` se muestran etiquetados.

Para elegir el backend, define `GREMTECH_BACKEND_URL` en `web/.env.local` (por defecto `http://127.0.0.1:8080`) y reinicia Vite.

## Versión publicada (video por el backend)

Con `GREMTECH_VIDEO_EN_BACKEND=1` al compilar (`npm run build`), las dos cámaras quedan configuradas sin
URL local: la web pide `/camera-stream` y `/area-camera-stream` al mismo dominio y el backend reparte el
video censurado que sube la visión con `--video-remoto casco|altura`. Las variables `*_EMPRESA` y
`*_KIND` se siguen usando igual. Ver `deploy/railway/README.md`.
