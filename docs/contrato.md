# Contrato de datos · v1.3 (propuesta, pendiente de acuerdo del equipo)

Cómo se hablan las piezas. Cada mensaje tiene un ejemplo en `docs/ejemplos/`: programa contra ese archivo y no esperes a la pieza vecina.

**v1.3 (propuesta):** agrega la escena del peligro para la simulación 3D (secciones 1b y 4b, alerta `PELIGRO_EN_PASO`). Todo lo de v1.2 sigue igual; lo nuevo es opcional y no rompe a quien no lo lea.

**Regla:** este contrato está congelado. Un cambio se acuerda antes de subirlo, se anota aquí y se regeneran los ejemplos (`python docs/generar_ejemplos.py`).

## Convenciones

- JSON en UTF-8, campos en español y `snake_case`.
- Horas del día como `"HH:MM"`; marcas de tiempo ISO 8601 con zona de Chile (`2026-12-19T11:42:05.120-03:00`).
- En las matrices de riesgo, `hora` es un entero de 8 a 17 que representa el bloque `HH:00` a `HH:59`. La colación (13) tiene riesgo cero.
- Ids: zonas `Z-A`, cuadrillas `C-XXX`, máquinas `M-XX`, tareas `T-XXX`, trabajadores `W-001`, escenarios `E-00` (el `E-00` es siempre el plan base), alertas `A-0001`, recomendaciones `R-0001`, instrucciones `I-0001`, restricciones `RZ-0001`.
- `es_ejemplo: true` marca respuestas de ejemplo. El motor real lo quita.
- Probabilidades entre 0 y 1. `indice` es relativo: 1,0 = 5 personas trabajando sin agravantes.

## Puertos (local)

| Servicio | Puerto |
|---|---|
| Motor (FastAPI) | 8000 |
| Backend (Spring Boot, incluye el agente general) | 8080 |
| App web (React) | 5173 |
| Postgres con PGVector | 5432 |
| Visión (agente de terreno) | sin puerto: solo envía |

## Códigos QR

| Tipo | Contenido | Uso |
|---|---|---|
| Zona | `ZONA:Z-B` | Fija la zona del portador hasta leer otro cartel |
| Trabajador | `TRAB:W-001` | Identifica; con consentimiento vigente deja de censurar |
| Peligro (opcional) | `PELIGRO:CARGA`, `PELIGRO:CAIDA`, `PELIGRO:DESORDEN` | Activa ese peligro en la zona y hora actual |

## Objetos de la demo

La utilería es simple: cascos, chalecos, QR, sillas y una escalera.

| Lo que ve el detector | `codigo` en el evento | Representa | Factor del motor |
|---|---|---|---|
| `ladder` | `escalera` | Trabajo en altura | `altura` (caídas x3,0) |
| `chair` | `silla` | Objeto peligroso o carga | `maquina_carga` (golpes x2,5) |
| QR `PELIGRO:CARGA` | `PELIGRO:CARGA` | Igual que silla | `maquina_carga` |
| QR `PELIGRO:CAIDA` | `PELIGRO:CAIDA` | Igual que escalera | `altura` |
| 3 o más de `wooden planks`, `bricks`, `box` en el suelo | `material_desordenado` | Materiales desordenados en el paso | `desorden` (caídas x1,5) |
| QR `PELIGRO:DESORDEN` | `PELIGRO:DESORDEN` | Igual que material desordenado | `desorden` |

Una persona está "cerca" de un objeto si la distancia horizontal entre centros es menor que 1,5 veces la altura de la persona en la imagen.

## Roles del trabajador

El rol sale del QR (`TRAB:W-001` → ficha del trabajador), nunca de la apariencia. Valores: `constructor`, `soldador`, `operador_maquinaria`, `ingeniero`, `prevencionista`, `supervisor`. El color del casco (`color_casco`) es solo una pista para personas sin QR; no decide nada.

## Dos agentes

- **Agente de terreno** (visión + reglas de alerta del backend + voz en el celular del portador): ve, alerta al instante y cumple restricciones. Sin modelo de lenguaje o con `claude-haiku-5-5` solo para redactar.
- **Agente general** (`claude-sonnet-5-5` con el motor): planifica el día, recomienda y propone instrucciones.

Cómo se hablan:
1. Terreno → general: una alerta de severidad `alta` dispara `POST /api/recomendaciones` con `origen: "escalamiento"` y `alerta_id` (`recomendacion_peticion.json`).
2. General → persona: la recomendación trae `instrucciones[]` en `borrador`. Nada sale sin aprobación del jefe de obra.
3. General → terreno: al aprobar, el backend envía cada instrucción por WS (`ws_instruccion.json`) y la deja vigente en `GET /api/restricciones/vigentes` (`restricciones_vigentes.json`).
4. Terreno → general: visión confirma con `POST /api/instrucciones/{id}/acuse` (`instruccion_acuse.json`) y, si alguien sin rol permitido entra a la zona restringida, alerta `ZONA_RESTRINGIDA` (`ws_alerta_restringida.json`).

## 1. Visión → backend

`POST /api/eventos`, cada 1 s o cuando algo cambia. Ejemplo: `observacion.json`.

| Campo | Tipo | Nota |
|---|---|---|
| `tipo` | `"observacion"` | |
| `ts`, `camara`, `zona`, `fps` | texto, texto, texto o null, número | `zona` es null si aún no se lee un cartel |
| `fuente` | `webcam`, `video` o `fija` | `video` = archivo de una obra real procesado con el mismo código |
| `personas[]` | `track`, `trabajador` (id o null), `rol` (o null), `consentimiento`, `casco`, `color_casco` (o null), `chaleco`, `cerca_de[]` | `cerca_de` usa los `codigo` de la tabla de objetos |
| `peligros[]` | `codigo`, `fuente` (`detector` o `qr`) | |
| `ambiente` | `temperatura_c`, `humedad`, `fuente` (`pronostico`, `sensor`, `manual`) | Opcional |

Nunca viaja una imagen en el evento. El video censurado va aparte, de visión a la app (formato por definir: MJPEG por HTTP es lo más simple).

Visión consulta cada 10 s:
- `GET /api/consentimientos/vigentes` (`consentimientos_vigentes.json`): solo esos `codigos` se muestran sin censura. Soporta `?camara=` o header `X-Camara`, `?incluir_detalle=true` (incluye `rol`, `cuadrilla`, `fecha_consentimiento` y `valido_hasta`) e `If-None-Match` (responde `304 Not Modified` si el `ETag` coincide, registrando igualmente el heartbeat de la cámara); responde siempre con `Cache-Control: no-store, no-cache, must-revalidate, max-age=0`, `Pragma: no-cache`, `ETag` y `X-Consentimiento-Version`.
- `GET /api/restricciones/vigentes` (`restricciones_vigentes.json`): zonas restringidas, horario y roles permitidos.
- `WS /ws/obra?cliente=vision&camara=...`: push inmediato de eventos `tipo: "consentimiento"` para revocación o cambio de rol en `< 1 s` (el polling HTTP cada 10 s permanece como respaldo y aplica TTL fail-closed en visión).

### 1b. Escena del peligro (v1.3, propuesta)

`POST /api/escenas`, un envío por peligro, aparte del evento `observacion` (que sigue sin llevar imágenes). Ejemplo: `escena.json` (sintético, sin personas; lo genera `python docs/generar_escena_ejemplo.py`).

| Campo | Tipo | Nota |
|---|---|---|
| `tipo` | `"escena"` | |
| `ts`, `camara`, `fuente`, `zona` | como `observacion` | `zona` es obligatoria (si falta, `400`): la escena se asigna a una zona |
| `ancho`, `alto` | enteros | Tamaño de `fondo_jpg` |
| `fondo_jpg` | base64 (sin `data:`) | Cuadro **ya censurado** (JPEG). Nunca el original |
| `profundidad_png` | base64 (sin `data:`) | Profundidad relativa de 8 bits, más claro = más cerca, calculada **sobre el cuadro ya censurado** |
| `profundidad_ancho`, `profundidad_alto` | enteros | Tamaño de `profundidad_png` (hasta 384 de ancho) |
| `peligros[]` | `codigo` (`silla` o `escalera`), `confianza`, `caja` `[x1,y1,x2,y2]` en píxeles de `fondo_jpg` | Los `codigo` son los de la tabla de objetos |
| `modelo_profundidad` | texto | Para dejar constancia |
| `ilustrativa` | `true` | Siempre: es una reconstrucción aproximada, no una medición ni una predicción |
| `es_ejemplo` | `true` | Solo en el ejemplo; visión no lo envía |

Cuándo la envía visión (`--escenas`): silla o escalera vistas en una zona durante 3 s seguidos, como máximo una escena por zona y peligro cada 2 min (ambos números son `criterio`). Sin zona (QR de zona sin leer) no se envía. Pesa unos 250 KB; la profundidad tarda unos 4 s en CPU, en un hilo aparte.

Privacidad: la imagen sale pixelada por la misma censura del video (quien tiene consentimiento vigente aparece nítido, igual que en En vivo). Ningún campo lleva trabajador ni track. El backend las guarda 24 h (`criterio`) y no las expone fuera de la red de la obra.

Para pruebas fuera de la jornada (18:00 a 07:59), el backend soporta opcionalmente la variable de entorno `EVENTOS_HORA_SIMULADA` (`8` a `17`, vacía por defecto). Cuando está activa, sustituye la hora efectiva del evento (tanto `hora` como la hora de `ts`, preservando `ts_original` y marcando `hora_simulada: true` en la respuesta) para actualizar la matriz 08–17 y evaluar restricciones horarias `RZ-*`.

## 2. Backend → app y celular

`WS /ws/obra`. Todos los mensajes tienen `tipo`:

| `tipo` | Cuándo | Ejemplo |
|---|---|---|
| `alerta` | Persona no identificada, sin EPP, cerca de peligro, zona sobre capacidad, riesgo alto | `ws_alerta.json` |
| `riesgo` | El riesgo cambió por una observación (celdas antes y después) | `ws_riesgo.json` |
| `observacion` | Reenvío del evento de visión, para el panel En vivo | `observacion.json` |
| `instruccion` | El jefe aprobó una recomendación con instrucciones; el celular lee `mensaje_voz` | `ws_instruccion.json` |
| `consentimiento` | Se otorgó, actualizó (rol de un vigente) o revocó el consentimiento de un trabajador (`accion: "otorgado" \| "actualizado" \| "revocado"`, `trabajador`, `qr_codigo`, `consentimiento`, `estado_consentimiento`, `rol`, `motivo`, `valido_hasta`, `codigos_vigentes`, `version`, `ts`; sin `alias`) | — |

Una `alerta` puede traer `escena_id` (v1.3, opcional): la escena que la originó, para abrir la simulación desde ella.

Códigos de alerta: `PELIGRO_EN_PASO` (v1.3: `media`; silla o escalera en una zona sin que haya una persona cerca, la crea el backend al recibir una escena y lleva `escena_id`), `PERSONA_NO_IDENTIFICADA`, `SIN_CONSENTIMIENTO`, `SIN_CASCO`, `SIN_CHALECO`, `CERCA_DE_PELIGRO`, `ZONA_SOBRE_CAPACIDAD`, `ZONA_RESTRINGIDA`, `MATERIAL_DESORDENADO`, `RIESGO_ALTO_PROXIMA_HORA`, `ZONA_SIN_REVISAR`. Severidad: `baja`, `media`, `alta`. Repetición: `SIN_CASCO`, `SIN_CHALECO`, `PERSONA_NO_IDENTIFICADA`, `SIN_CONSENTIMIENTO` y `CERCA_DE_PELIGRO` como máximo una vez cada 5 min por zona y trabajador (o por zona si no hay QR), sin importar el `track`, que cambia cuando la detección pierde a la persona (`ALERTAS_COOLDOWN_PERSONA_SEGUNDOS`, 300 por defecto). Las demás, una cada 30 s por zona, código y `track`.

Distinción de privacidad (fail-closed):
- `PERSONA_NO_IDENTIFICADA` (`alta`): persona sin QR o con QR no registrado en BD. **Sí** cuenta en `no_identificadas` del motor.
- `SIN_CONSENTIMIENTO` (`media`): trabajador con QR registrado en BD pero sin consentimiento vigente/revocado, o no confirmado por cámara. Sigue censurado (`consentimiento: false`), **no** cuenta en `no_identificadas` del motor (evita inflar el riesgo físico por privacidad) y no escala automáticamente al optimizador.

## 3. Backend → motor

El backend convierte el Excel en `plan` (`plan.json`) y agrupa los eventos de la última hora por zona en `observado` (`observado.json`, una fila por zona y hora observada).

### `plan`
Mismas hojas y columnas que `obra_ejemplo.xlsx`: `obra`, `zonas`, `cuadrillas`, `maquinas`, `tareas`, `trabajadores` (con `rol`; `cuadrilla` puede ir vacía para ingeniero o prevencionista). En JSON, los sí/no son `true`/`false` y `depende_de` es una lista.

### `observado[]`
| Campo | Nota |
|---|---|
| `zona`, `hora`, `ts` | Bloque observado |
| `personas` | El motor toma el máximo entre lo planificado y lo visto (la cámara ve solo una parte de la zona): una observación nunca baja el riesgo de su bloque |
| `no_identificadas`, `sin_casco`, `sin_chaleco`, `cerca_de_peligro` | Conteos (`no_identificadas` solo incluye personas sin QR o con QR no registrado; excluye trabajadores registrados sin consentimiento) |
| `peligros[]` | `codigo` de la tabla de objetos |
| `temperatura_c`, `humedad` | Opcional |

### `clima[]` (opcional, v1.2)
Pronóstico por hora: `{hora, temperatura_c, humedad}`, de 8 a 17. Lo trae el backend de Open-Meteo (Las Condes, sin clave). Si falta, el motor usa un perfil típico de verano. Si una celda tiene observación con temperatura, manda la observación.

### `POST /simular`
Petición: `{plan, observado, clima, n_sim, semilla}` (`simular_peticion.json`).
Respuesta (`simular_respuesta.json`):
- `riesgo_jornada`: `prob` de al menos un incidente en la jornada, `ic95`, `incidentes_cada_1000`.
- `celdas[]`: una por zona y hora, con `personas`, `prob`, `ic95`, `prob_caida`, `prob_golpe`, `indice` y `aportes`. `aportes` es la fracción del riesgo de la celda que explica cada factor; suman 1 o menos, y el resto es la base.
- `termino`: hora de término `p50` y `p90`.
- `convergencia[]`: `n` y `ancho_ic95`.

`GET /api/riesgo?fecha=` del backend devuelve esta misma respuesta.

### `POST /optimizar`
Petición: `{plan, observado, clima, atraso_max_h, n_sim, semilla}` (`optimizar_peticion.json`).
Respuesta (`optimizar_respuesta.json`): `recomendado` (id) y `escenarios[]` con `id`, `nombre`, `cambios[]`, `riesgo`, `ic95`, `reduccion_pct`, `atraso_h`, `termino_p50` y `no_dominado`.

Tipos de `cambios`:
| `tipo` | Campos |
|---|---|
| `mover_hora` | `tarea`, `de`, `a` (horas) |
| `cambiar_zona` | `cuadrilla`, `de`, `a` (zonas) |

El optimizador real (`MOTOR_MODO=real`) solo propone `mover_hora`. `escenarios[0]` es siempre `E-00`, el plan base; el resto viene del menor al mayor riesgo. `recomendado` es el de menor riesgo con `atraso_h <= atraso_max_h` y una baja real frente al base; si no hay ninguno, es `E-00`. `atraso_h` es la diferencia de término P50 con el plan base (no baja de 0).

Campos opcionales que agrega el modo real (el ejemplo no los trae; no rompen a quien no los lea): en la respuesta `candidatos_evaluados` y `duracion_ms`; en cada escenario `atraso_p90_h` y `termino_p90`.

### `GET /fuentes`
Sin petición. Respuesta (`fuentes.json`): `resumen` (`parametros`, `con_fuente`, `criterio`, `ids_criterio`), `aviso`, `supuestos[]`, `parametros[]` y `datos[]`. Cada parámetro trae `id`, `nombre`, `valor`, `unidad`, `afecta`, `tipo` (`oficial`, `literatura`, `ajuste`, `dato` o `criterio`), `con_fuente`, `fuente` y una `cita` con la forma de `citas[]` de la recomendación (`fuente`, `referencia`, `fragmento`). Lo que sale de `valor` se lee del código del motor, así que no se desfasa. Los de tipo `criterio` no tienen fuente: el agente debe decirlo.

### `GET /salud`
`{estado, modo, version, ultima_simulacion_ms}` (`salud.json`). `modo` es `ejemplo` o `real` (variable `MOTOR_MODO`).

## 4. App y agente → backend

| Ruta | Quién | Petición | Respuesta |
|---|---|---|---|
| `POST /api/recomendaciones` | App (botón), tarea horaria o escalamiento | `{origen, alerta_id}` (`recomendacion_peticion.json`); `origen`: `boton`, `horaria`, `escalamiento` | `recomendacion.json` (estado `borrador`, con `instrucciones[]`) |
| `GET /api/recomendaciones/{id}` | App | — | `recomendacion.json` |
| `POST /api/recomendaciones/{id}/decision` | Jefe de obra | `decision_peticion.json` | Recomendación con estado `aprobada` o `rechazada`; si se aprueba, envía sus instrucciones |
| `GET /api/restricciones/vigentes` | Visión | — | `restricciones_vigentes.json` |
| `POST /api/instrucciones/{id}/acuse` | Visión o celular | `instruccion_acuse.json`; `estado`: `recibida`, `cumplida`, `no_aplica` | Instrucción actualizada |
| `POST /api/alertas/{id}/falso-positivo` | Supervisor | `{motivo}` | Alerta marcada |
| `GET /api/trabajadores` | App / Prevencionista | Query opcionales: `consentimiento`, `rol`, `cuadrilla`, `q` | Lista de trabajadores |
| `GET /api/trabajadores/siguiente-id` | Prevencionista | — | `{id, qr_codigo, qr_url}` |
| `GET /api/trabajadores/{id}` | App / Prevencionista | — | Ficha del trabajador |
| `POST /api/trabajadores` | Prevencionista | `trabajador_peticion.json` (`id` opcional; autogenera `W-XXX`, normaliza `TRAB:`, soporta `alias_alternativos[]`, rechaza RUT exacto o embebido en `alias`/`alias_alternativos`) | Trabajador (`409 CONFLICTO` si `id`, `alias` o `alias_alternativos` colisionan) |
| `POST /api/trabajadores/lote` | Prevencionista | `{trabajadores: [...]}` (máx. 100, atómico) | `{total, trabajadores[]}` (`201`; `400`/`409` sin guardar parciales) |
| `PUT /api/trabajadores/{id}` | Prevencionista | `{alias, alias_alternativos, rol, cuadrilla}` (no altera `consentimiento`; si cambia `rol` de un vigente notifica por WS) | Trabajador actualizado (`409` si alias duplicado) |
| `POST /api/trabajadores/{id}/consentimiento` | Prevencionista | `consentimiento_peticion.json` (`aceptado: false` → `400`; `valido_hasta` opcional `YYYY-MM-DD >= fecha`; rechaza RUT en `firmado_por`) | Trabajador con consentimiento |
| `DELETE /api/trabajadores/{id}/consentimiento` y `POST /api/trabajadores/{id}/consentimiento/revocar` | Prevencionista | Opcional `{motivo, revocado_por}` (o query params) | Revoca (conserva `fecha_consentimiento`): vuelve a censurarse |
| `GET /api/trabajadores/{id}/consentimiento/historial` | Prevencionista / Auditoría | — | Historial descendente `OTORGADO`/`REVOCADO` |
| `GET /api/consentimientos/historial` | Prevencionista / Auditoría | Query opcionales: `trabajador_id`, `accion`, `desde`, `hasta`, `limit` (`1..500`) | Historial global filtrable `OTORGADO`/`REVOCADO` |
| `GET /api/consentimientos/historial/export` | Prevencionista / Auditoría | Mismos filtros que `/api/consentimientos/historial` | CSV UTF-8 descargable (con protección contra CSV injection) |
| `GET /api/trabajadores/{id}/qr` | App | Query opcional: `size` (`128..1024`) | Imagen PNG Nivel M con `TRAB:{id}` (`X-QR-Content`, cache Caffeine) |
| `GET /api/trabajadores/{id}/qr/etiqueta` | App / Prevencionista | — | Etiqueta SVG imprimible `10cm × 12cm` para casco (`PENDIENTE`/`VIGENTE`/`EXPIRADO`/`REVOCADO`) |
| `GET /api/qr/generar` | App / Prevencionista | Query: `codigo` (`TRAB:`, `ZONA:`, `PELIGRO:`, `MAQ:`), `size` (`128..1024`) | Imagen PNG Nivel M (`X-QR-Content`, cache Caffeine) |
| `POST /api/qr/verificar-imagen` | App / Visión | Multipart `archivo` (o `file`) o body `image/png` (+ opcional `camara` / `X-Camara`) | Decodifica PNG y devuelve consulta fail-closed (`decodificado`, `qr_decodificado`) |
| `GET /api/consentimientos/vigentes` | Visión | Opcional: `incluir_detalle=true`, `camara` / `X-Camara`, `If-None-Match` | `consentimientos_vigentes.json` (`200` o `304`, `no-store`, `ETag`, `X-Consentimiento-Version`) |
| `GET /api/consentimientos/estado-vision` | App / Diagnóstico | — | Telemetría multi-cámara (`vision_activa`, `sincronizado`, `camaras_activas`, `camaras[]`, `total_consultas_qr`, `total_not_modified`, `consentimientos_expirados`, versión y conteos) |
| `GET /api/qr/consultar` | Visión / App | Query: `codigo` (`TRAB:`, `ZONA:`, `PELIGRO:`/`MAQ:`), opcional `camara` / `X-Camara` | Validación individual fail-closed (`censurar: true` ante pendiente/revocado/expirado/desconocido) |
| `POST /api/qr/consultar-lote` | Visión / App | `{codigos: [...]}` (máx. 100), opcional `camara` / `X-Camara` | Resultados en orden + resumen + `version_consentimientos` |
| `POST /api/plan` | Oficina técnica | Excel (multipart, campo `archivo`, opcional `?estricto=true` y `?cargado_por=`) | `{ok, errores[], errores_detalle[], errores_por_hoja{}, advertencias[], advertencias_detalle[], resumen{}, almacenamiento{}, plan}` (persiste en `planes_obra`) |
| `POST /api/plan/validar` | Oficina técnica | Excel (multipart, campo `archivo`, opcional `?estricto=true`) | Dry-run sin guardar (`guardado: false`) con errores/advertencias por hoja, fila y columna |
| `GET /api/plan/plantilla` | Oficina técnica / App | Query opcional: `con_ejemplo=true\|false` | Descarga plantilla `.xlsx` sin color azul (desplegables + hoja `Instrucciones`) |
| `GET /api/plan/exportar` | Oficina técnica / App | — | Exporta el plan actualmente activo a `.xlsx` sin color azul |
| `GET /api/plan/esquema` | App / Documentación | — | Metadatos de hojas, columnas obligatorias/opcionales, validaciones y paleta sin azul |
| `GET /api/plan/estado` | App / Diagnóstico | — | Estado, versión, SHA-256 y conteos del plan activo (`persistido_en_bd`) |
| `GET /api/plan/historial` | Oficina técnica | Query opcional: `limit` (`1..100`) | Historial descendente de versiones almacenadas |
| `GET /api/plan/historial/{id}` | Oficina técnica | — | Detalle completo (`plan`, `advertencias_detalle`) de una versión |
| `POST /api/plan/historial/{id}/activar` | Oficina técnica | — | Restaura una versión previa como activa, sincroniza trabajadores y recalcula riesgo |

Las citas de la recomendación (`citas[]`) traen `fuente`, `referencia` y `fragmento`, y salen de `buscar_normativa`. Ningún número de la recomendación lo escribe el modelo: vienen del motor.

### 4b. Escenas (v1.3, propuesta)

| Ruta | Quién | Petición | Respuesta |
|---|---|---|---|
| `POST /api/escenas` | Visión | `escena.json` | `201` con `{ok, id, zona, hora, alerta_id}` (`E-0001`, ...) y la alerta `PELIGRO_EN_PASO` enviada por WS. `alerta_id` es `null` si esa alerta cayó en el enfriamiento de 30 s (misma zona y código). `400 ERROR_VALIDACION` si falta o no existe la `zona`, si un `codigo` no es `silla` o `escalera`, o si una imagen no es base64 puro de un JPEG (`fondo_jpg`) o un PNG (`profundidad_png`) |
| `GET /api/escenas?fecha=&zona=&estado=` | App (prevencionista, supervisor) | — | Lista **sin imágenes**: `id`, `ts`, `zona`, `hora`, `peligros[]`, `estado`, `alerta_id`, `es_ejemplo`. `fecha` es `AAAA-MM-DD`; un filtro inválido da `400` |
| `GET /api/escenas/{id}` | App | — | La escena completa, con imágenes, `estado`, `motivo`, `alerta_id` e `ilustrativa: true`. `404` si no existe |
| `PATCH /api/escenas/{id}` | Supervisor | `{estado, motivo}`; `estado`: `abierta`, `despejada`, `falso_positivo` (este último exige `motivo`, si no `400`) | Escena actualizada; `falso_positivo` también marca la alerta |
| `GET /api/escenas/{id}/impacto` | App | — | Riesgo de la celda (zona, hora) **con** el peligro y **sin** él: dos llamadas a `POST /simular` del motor, una con `peligros[]` en `observado` y otra sin. Lo escribe el motor, no la simulación |

`impacto` trae `escena_id`, `zona`, `hora`, `peligros[]`, `con` y `sin` (de la celda: `personas`, `prob`, `ic95`, `prob_caida`, `prob_golpe`, `indice`), `reduccion_pct` (`(con - sin) / con`, sobre el `indice` de la celda: es la cifra que ve el supervisor y trae más resolución que `prob`, que el motor redondea a 6 decimales), `sin_efecto`, `lectura`, `factores_criterio[]`, `n_sim`, `semilla` y una `nota`. El motor trata `silla` como `maquina_carga` y `escalera` como `altura`; cada elemento de `factores_criterio[]` trae `codigo`, `factor`, `multiplicador`, `tipo`, `con_fuente` y `fuente`, leídos de `GET /fuentes` del motor (hoy x2,5 y x3,0, ambos `criterio` sin fuente): la pantalla debe decirlo según `tipo`.

Cómo se arma: `con` fuerza los códigos de la escena en la fila `(zona, hora)` de `observado` y `sin` los quita; las demás filas van iguales, con el mismo plan y la misma semilla. Se defiende el riesgo relativo, no la probabilidad absoluta. Quitar el peligro puede no cambiar nada, y entonces `reduccion_pct` da 0 y `sin_efecto` dice por qué (`lectura` trae la frase para la pantalla): `sin_personas` (el motor no calcula riesgo sin gente en la celda), `colacion` (13:00, riesgo cero) o `factor_ya_en_plan` (el plan ya activa ese factor en la celda y el motor no lo suma dos veces; hoy pasa con `silla` y `escalera` en Z-B a las 10 y 11). Con efecto, `sin_efecto` es `null`.

Errores de `impacto`: `502 MOTOR_NO_DISPONIBLE` si el motor no responde o contesta un ejemplo (`es_ejemplo: true`): no se usa el JSON de ejemplo como respaldo; `409` si la hora de la escena está fuera de la jornada (08:00 a 17:59), porque el motor no tiene celda; `404` si la escena no existe.

`PATCH`: `estado` inválido da `400`. Marcar `falso_positivo` marca la alerta una sola vez (volver a `abierta` no la desmarca, igual que `/api/alertas/{id}/falso-positivo`).

## 5. Herramientas del agente

| Herramienta | Llama a |
|---|---|
| `consultar_estado_obra` | Datos del backend (eventos y alertas recientes) |
| `simular_escenario` | `POST /simular` del motor |
| `optimizar` | `POST /optimizar` del motor |
| `buscar_normativa` | RAG en PGVector |
| `citar_fuentes` | `GET /fuentes` del motor: fuente de cada parámetro del modelo, para citarla y para decir qué es `criterio` |
| `proponer_plan` | Guarda la recomendación como `borrador`, con sus `instrucciones[]` (por ahora solo `restringir_zona`) |

## Lo que todavía no está fijo

- Formato del video censurado de visión a la app.
- v1.3: decidido en el backend: tabla `escenas` con las imágenes en base64 como `TEXT` (sin `bytea` ni archivos) y retención de 24 h (`criterio`, configurable con `gremtech.escenas.retencion-horas`). Sigue abierto si se exportan en el reporte y qué zonas cuentan como "de paso" (hoy cualquier zona con un peligro).
- Video de obra real para la segunda demo: solo con permiso de la obra y de quienes aparecen, o con licencia pública que lo permita.
- Valores de la obra de ejemplo y de los factores: son provisionales hasta la mentoría.
