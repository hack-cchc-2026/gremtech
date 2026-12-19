# Backend

Spring Boot + Postgres (PGVector) + WebSocket. Puerto 8080.

- Recibe eventos de visión, emite alertas, guarda trabajadores y consentimientos, carga el Excel y llama al motor.
- El agente general (Claude + RAG) vive en un paquete propio `agente`.
- Conexión entre agentes: alerta `alta` → `POST /api/recomendaciones` con `origen: escalamiento`; al aprobar una recomendación, enviar sus `instrucciones` por WS (`tipo: instruccion`) y publicarlas en `GET /api/restricciones/vigentes`. Ver "Dos agentes" en el contrato.
- Postgres: `docker compose up -d db` desde la raíz.
- Motor con respuestas de ejemplo: `docker compose up -d motor` o ver `motor/README.md`.

Rutas, mensajes y ejemplos: `docs/contrato.md` y `docs/ejemplos/`.

## Trabajadores, consentimientos y conexión QR–Visión (API REST/WS)

- **Gestión de trabajadores, alias e IDs:** `GET /api/trabajadores` (filtros `consentimiento`, `rol`, `cuadrilla`, `q` sobre id, `TRAB:{id}`, alias y `alias_alternativos`), `GET /api/trabajadores/siguiente-id`, `GET /api/trabajadores/{id}`, `POST /api/trabajadores` (autogenera `W-XXX` via `findAllIds()` si `id` viene nulo/vacío y normaliza minúsculas o prefijo `TRAB:`), `POST /api/trabajadores/lote` (alta masiva atómica, máx. 100) y `PUT /api/trabajadores/{id}` (actualiza `alias`, `alias_alternativos`, `rol` y `cuadrilla` sin tocar `consentimiento`; si cambia `rol` de un vigente notifica por WS). Normaliza espacios, bloquea RUT chilenos exactos **o embebidos** en `alias`, `alias_alternativos` y `firmado_por` (Ley 19.628) y responde `409 CONFLICTO` ante colisiones o `DataIntegrityViolationException`.
- **Consentimiento, expiración, revocación y auditoría:** `POST /api/trabajadores/{id}/consentimiento` (`aceptado: false` → `400`, `valido_hasta` opcional `YYYY-MM-DD >= fecha` con degradación automática fail-closed a `expirado`), `DELETE /api/trabajadores/{id}/consentimiento` y alias `POST /api/trabajadores/{id}/consentimiento/revocar` (aceptan `motivo` y `revocado_por` por body JSON o query params y conservan `fecha_consentimiento`), `GET /api/trabajadores/{id}/consentimiento/historial`, `GET /api/consentimientos/historial` (filtros `trabajador_id`, `accion`, `desde`, `hasta`, `limit`) y `GET /api/consentimientos/historial/export` (CSV UTF-8 protegido contra formula injection). La carga Excel (`POST /api/plan`) no reactiva consentimientos revocados ni pisa firmas activas, y `DemoDataSeeder` registra los consentimientos demo en `consentimiento_historial`.
- **QR ZXing (Nivel M):** `GET /api/trabajadores/{id}/qr?size=128..1024`, `GET /api/qr/generar?codigo=...&size=...` (`TRAB:`, `ZONA:`, `PELIGRO:`, `MAQ:`), `GET /api/trabajadores/{id}/qr/etiqueta` (SVG `10cm × 12cm` con estado `PENDIENTE`/`VIGENTE`/`EXPIRADO`/`REVOCADO` y escape XML seguro) y `POST /api/qr/verificar-imagen` (multipart `archivo` o `image/png` → decodifica y consulta fail-closed).
- **Sincronización con Visión (fail-closed):**
  - `GET /api/consentimientos/vigentes` responde `{ts, codigos}` (o detalle con `?incluir_detalle=true`, incluyendo `valido_hasta`) con `Cache-Control: no-store, no-cache, must-revalidate, max-age=0`, `Pragma: no-cache`, `ETag` y `X-Consentimiento-Version`; soporta `If-None-Match` → `304 Not Modified` y registra heartbeat por `?camara=` o header `X-Camara`.
  - `GET /api/consentimientos/estado-vision` expone telemetría **multi-cámara** (`vision_activa`, `sincronizado`, `camaras_activas`, `camaras[]`, `total_polls`, `total_not_modified`, `total_consultas_qr`, `consentimientos_expirados`, versión y conteos).
  - `GET /api/qr/consultar?codigo=...` y `POST /api/qr/consultar-lote` aceptan `?camara=`/`X-Camara` y aplican `censurar: true` por defecto ante pendientes, revocados, expirados, no registrados o desconocidos.
- **Validación fail-closed en `POST /api/eventos`:** normaliza `TRAB:W-XXX` → `W-XXX` y contrasta `rol` y vigencia efectiva contra BD. Sin QR o con QR no registrado fuerza `consentimiento: false`, suma a `no_identificadas` y emite `PERSONA_NO_IDENTIFICADA` (`alta`); trabajador registrado sin consentimiento/revocado/expirado (o no confirmado por cámara) fuerza `consentimiento: false`, emite `SIN_CONSENTIMIENTO` (`media`) y **no** suma a `no_identificadas` del motor.
- **Hora simulada para pruebas nocturnas:** variable opcional `EVENTOS_HORA_SIMULADA` (`8..17`, vacía por defecto) que fija la hora efectiva del evento (y el `LocalTime` de `ts`) devolviendo `hora_simulada: true` y `ts_original`.
- **WebSocket `/ws/obra`:** emite `tipo: "consentimiento"` (`accion: "otorgado" | "actualizado" | "revocado"`, `trabajador`, `qr_codigo`, `consentimiento`, `estado_consentimiento`, `rol`, `valido_hasta`, `codigos_vigentes`, `version`, `ts`) **sin** el campo `alias`.
- **Caché y observabilidad (Spring Boot 4.2.1):** usa `CaffeineCacheManager` (`caffeine` `3.3.1` vía BOM) exclusivamente para PNG estáticos de QR (`qrPng`, `qrGenericoPng`, `maximumSize: 512`, `expireAfterAccess: 30m`, `recordStats`); las lecturas de consentimiento nunca se cachean. Actuator expone `/actuator/health` (incluyendo `consentimientoVision`, siempre `UP` con detalles diagnósticos) y `/actuator/metrics` (`gremtech.vision.*`, `gremtech.consentimientos.*`, `gremtech.trabajadores.registrados`).
- **Nota de integración para `web/`:** `web/src/main.jsx` (rama `origin/integracion`) envía hoy `id: 'W-' + crypto.randomUUID()` en `POST /api/trabajadores`, incompatible con `^W-\d{3,}$` (backend y visión). Al integrar, basta omitir `id` o previsualizarlo con `GET /api/trabajadores/siguiente-id`.

Pruebas automatizadas: `./mvnw test`.
