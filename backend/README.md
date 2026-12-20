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

## Planificación Excel sin color azul, validación y persistencia

- **Plantilla oficial sin color azul (`ExcelPlanTemplateService`):** `GET /api/plan/plantilla?con_ejemplo=true|false` (plantilla vacía cacheada en Caffeine `planPlantillaVacia`), `GET /api/plan/exportar` (plan activo a `.xlsx`) y `GET /api/plan/esquema`. Paleta neutra/cálida (`#262626` carbón obligatorio, `#57534E` piedra opcional, `#D97706` ámbar, `#F5F5F4`/`#D6D3D1`, oliva y rojo ladrillo; **0% tonos azules**, `B <= R && B <= G`). Incluye 6 hojas de datos con encabezados en fila 0 (`Obra`, `Zonas`, `Cuadrillas`, `Maquinas`, `Tareas`, `Trabajadores` con `alias_alternativos` opcional), validaciones desplegables nativas y 7ª hoja `Instrucciones`.
- **Validación exhaustiva (`ExcelPlanParser`):** valida firma mágica OOXML (`PK\x03\x04`), tamaño/filas máximas, hojas y encabezados (tolerando mayúsculas y tildes, ignorando `Instrucciones`), celdas nativas de fecha/hora/booleano/fórmula (solo valor cacheado), obligatoriedad alineada 100% con `motor/app/modelos.py` (`min_length >= 1`, `personas >= 1`, `capacidad_personas >= 1`, `dur_* > 0`, `material` nunca `null`, `peso_kg >= 0`, `desde < hasta`), IDs duplicados, dependencias circulares DFS (`DEPENDENCIA_CIRCULAR`), y trabajadores según Ley 19.628 (ID `W-XXX`, sin RUT exacto ni embebido en `alias`/`alias_alternativos`). Reporta `errores_detalle[]` (`hoja`, `fila`, `columna`, `codigo`, `severidad`, `valor`, `mensaje`), `errores_por_hoja{}`, `advertencias[]` (ej. `TAREA_EN_COLACION`, promovibles a error con `?estricto=true`) y `resumen{}`.
- **Persistencia, historial y salud (`PlanPersistenceService` / `PlanActivoStore`):** almacena cada plan válido en tabla `planes_obra` (versión correlativa, SHA-256, `activo`, `advertencias_json`), restaura automáticamente el plan activo desde BD al arrancar (con fallback a `docs/ejemplos/plan.json`), expone `POST /api/plan/validar` (dry-run), `GET /api/plan/estado`, `GET /api/plan/historial`, `GET /api/plan/historial/{id}` y `POST /api/plan/historial/{id}/activar`, registra contadores Micrometer (`gremtech.plan.*`) y reporta salud en `/actuator/health` (`components.planObra`, siempre `UP`).

## Sistema de atención, insistencia y escalamiento de alertas

Para evitar que las alertas de seguridad se ignoren, el backend implementa un ciclo auditable con recordatorios, escalamiento progresivo por SLA, bloqueo operativo y trazabilidad en `alerta_atencion_historial` (todos los campos nuevos son aditivos respecto del contrato v1.3/v1.4):

- **Estados (`estado_atencion`):** `pendiente` → `en_atencion` (acuse confirmado, corre SLA de resolución) → `atendida` (acción correctiva registrada) o `descartada` (`falso_positivo: true` con motivo obligatorio).
- **Validaciones anti-ignorado y privacidad (Ley 19.628):**
  - `POST /api/alertas/{id}/falso-positivo` exige `motivo` (`3..500` caracteres, sin RUT).
  - `POST /api/alertas/{id}/atender` exige `rol` válido y `accion_tomada` (`5..500` caracteres, sin RUT). Al atender, limpia el cooldown para detectar reincidencias inmediatas.
  - `POST /api/alertas/{id}/acuse` exige `rol` válido; si la alerta alcanzó `nivel_escalamiento >= 2`, exige además `nota` consciente (`5..500` caracteres, sin RUT).
  - `POST /api/alertas/{id}/evaluar` persiste el criterio de riesgo del prevencionista (`alto`, `medio`, `bajo`); evaluar `alto` promueve `severidad_efectiva = "alta"` y `bloqueante = true`.
- **Insistencia y escalamiento progresivo (`gremtech.alertas.atencion.*`):**
  - Verificador periódico (`scheduler-enabled`, `check-interval-ms: 15000`; desactivado en `application-test.yml`).
  - Recordatorios periódicos por WS `tipo: "alerta_recordatorio"` con `mensaje_voz`, `patron_vibracion`, `recordatorios_enviados` y `detecciones_recurrentes` (incrementadas en cámara durante el cooldown sin duplicar alertas).
  - Nivel 1 (1× SLA de acuse): `bloqueante = true`, sube severidad (`baja -> media -> alta`), agrega `supervisor` y `prevencionista`, emite WS `tipo: "alerta_escalamiento"`.
  - Nivel 2 (2× SLA de acuse o SLA de resolución vencido en `en_atencion`): fija `severidad_efectiva = "alta"`, agrega `jefe_obra`, y escala al Agente General (`RecomendacionService.crearRecomendacion("escalamiento", alertaId)` + mensaje `agente` `accion: "escalamiento_alerta"`).
- **Endpoints REST y WebSocket:**
  - `GET /api/alertas` (filtros opcionales: `zona`, `estado_atencion`, `rol`, `solo_pendientes`), `GET /api/alertas/pendientes` (`rol`, `zona`, `trabajador`), `GET /api/alertas/metricas-atencion`, `POST /api/alertas/verificar-atencion`, `GET /api/alertas/{id}`, `GET /api/alertas/{id}/historial`.
  - En `/ws/obra`: `sync` y `sync_alertas` entregan `tipo: "alertas_pendientes"`; soporta acuse directo con `{"tipo": "acuse_alerta", "alerta_id": "A-0001", "rol": "portador", "usuario": "...", "nota": "..."}`.
  - Integrado con `PATCH /api/escenas/{id}` (`despejada` cierra la alerta vinculada como `atendida` manteniendo `falso_positivo: false`), `GET /api/recordatorios`, `GET /api/reportes/diario`, `HerramientasBackendService` y `static/ws-movil.html`.

Pruebas automatizadas: `./mvnw test`.
