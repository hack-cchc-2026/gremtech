# Backend

Spring Boot + Postgres (PGVector) + WebSocket. Puerto 8080.

- Recibe eventos de visión, emite alertas, guarda trabajadores y consentimientos, carga el Excel y llama al motor.
- El agente general (Claude + RAG) vive en un paquete propio `agente`.
- Conexión entre agentes: alerta `alta` → `POST /api/recomendaciones` con `origen: escalamiento`; al aprobar una recomendación, enviar sus `instrucciones` por WS (`tipo: instruccion`) y publicarlas en `GET /api/restricciones/vigentes`. Ver "Dos agentes" en el contrato.
- Postgres: `docker compose up -d db` desde la raíz.
- Motor con respuestas de ejemplo: `docker compose up -d motor` o ver `motor/README.md`.

Rutas, mensajes y ejemplos: `docs/contrato.md` y `docs/ejemplos/`.

## Trabajadores, consentimientos y conexión QR–Visión (API REST/WS)

- **Gestión de trabajadores e IDs:** `GET /api/trabajadores` (filtros `consentimiento`, `rol`, `cuadrilla`, `q`), `GET /api/trabajadores/siguiente-id`, `GET /api/trabajadores/{id}`, `POST /api/trabajadores` (autogenera `W-XXX` si `id` viene nulo/vacío y normaliza minúsculas o prefijo `TRAB:`), `PUT /api/trabajadores/{id}` (actualiza `alias`, `rol` y `cuadrilla` sin tocar `consentimiento`). Rechaza RUT chilenos en `alias` (Ley 19.628) y responde `409 CONFLICTO` ante `id` o `alias` duplicado (case-insensitive).
- **Consentimiento, revocación y auditoría:** `POST /api/trabajadores/{id}/consentimiento` (`aceptado: false` responde `400`), `DELETE /api/trabajadores/{id}/consentimiento` (acepta `motivo` y `revocado_por` por body JSON o query params) y `GET /api/trabajadores/{id}/consentimiento/historial` (log inmutable descendente `OTORGADO`/`REVOCADO`). La carga Excel (`POST /api/plan`) no reactiva consentimientos revocados ni pisa firmas activas.
- **QR ZXing (Nivel M):** `GET /api/trabajadores/{id}/qr?size=128..1024` entrega PNG decodificable (`TRAB:{id}`, header `X-QR-Content`) y `GET /api/trabajadores/{id}/qr/etiqueta` genera etiqueta SVG imprimible de `10cm × 12cm` con estado (`PENDIENTE`/`VIGENTE`/`REVOCADO`) y escape XML seguro.
- **Sincronización con Visión (fail-closed):**
  - `GET /api/consentimientos/vigentes` responde `{ts, codigos}` (o detalle con `?incluir_detalle=true`) con `Cache-Control: no-store, no-cache, must-revalidate, max-age=0`, `Pragma: no-cache`, `ETag` y `X-Consentimiento-Version`; registra cámara desde `?camara=` o header `X-Camara`.
  - `GET /api/consentimientos/estado-vision` expone telemetría de sincronización (`vision_activa`, `sincronizado`, `ultima_camara_poll`, `total_polls`, versión y conteos).
  - `GET /api/qr/consultar?codigo=...` y `POST /api/qr/consultar-lote` consultan códigos `TRAB:`, `ZONA:`, `PELIGRO:`/`MAQ:` aplicando `censurar: true` por defecto ante pendientes, revocados, no registrados o desconocidos.
- **Validación fail-closed en `POST /api/eventos`:** normaliza `TRAB:W-XXX` → `W-XXX` y contrasta `rol` y consentimiento contra BD. Sin QR o con QR no registrado fuerza `consentimiento: false`, suma a `no_identificadas` y emite `PERSONA_NO_IDENTIFICADA` (`alta`); trabajador registrado sin consentimiento/revocado (o no confirmado por cámara) fuerza `consentimiento: false`, emite `SIN_CONSENTIMIENTO` (`media`) y **no** suma a `no_identificadas` del motor.
- **Hora simulada para pruebas nocturnas:** variable opcional `EVENTOS_HORA_SIMULADA` (`8..17`, vacía por defecto) que fija la hora efectiva del evento (y el `LocalTime` de `ts`) devolviendo `hora_simulada: true` y `ts_original`.
- **WebSocket `/ws/obra`:** emite `tipo: "consentimiento"` (`accion: "otorgado" | "revocado"`, `trabajador`, `qr_codigo`, `codigos_vigentes`, `version`, `ts`) **sin** el campo `alias`.
- **Caché:** usa `spring-boot-starter-cache` (`@EnableCaching`) exclusivamente para el PNG estático del QR (`qrPng`); las lecturas de consentimiento nunca se cachean.

Pruebas automatizadas: `./mvnw test` (50/50 tests OK).
