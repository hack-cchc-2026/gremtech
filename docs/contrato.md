# Contrato de datos · v1.4 (propuesta, pendiente de acuerdo del equipo)

Cómo se hablan las piezas. Cada mensaje tiene un ejemplo en `docs/ejemplos/`: programa contra ese archivo y no esperes a la pieza vecina.

**v1.4 (propuesta):** multiempresa (sección 0), EPP por persona y por rol (`epp`, alerta `EPP_FALTANTE`), vista de arriba (`tipo: "area"`, sección 1c), instrucción `inspeccionar` entre el agente de área y el de terreno, mensajes `agente` para mostrar su conversación y planos como entrada (sección 4c). Todo es opcional: quien no lo lea sigue funcionando como en v1.3.

**v1.3:** escena del peligro para la simulación 3D (secciones 1b y 4b, alerta `PELIGRO_EN_PASO`).

**Regla:** este contrato está congelado. Un cambio se acuerda antes de subirlo, se anota aquí y se regeneran los ejemplos (`python docs/generar_ejemplos.py`).

## Convenciones

- JSON en UTF-8, campos en español y `snake_case`.
- Horas del día como `"HH:MM"`; marcas de tiempo ISO 8601 con zona de Chile (`2026-12-19T11:42:05.120-03:00`).
- En las matrices de riesgo, `hora` es un entero de 8 a 17 que representa el bloque `HH:00` a `HH:59`. La colación (13) tiene riesgo cero.
- Ids: zonas `Z-A`, cuadrillas `C-XXX`, máquinas `M-XX`, tareas `T-XXX`, trabajadores `W-001`, escenarios `E-00` (el `E-00` es siempre el plan base), alertas `A-0001`, recomendaciones `R-0001`, instrucciones `I-0001`, restricciones `RZ-0001`, empresas `EMP-01` (v1.4), mensajes entre agentes `M-0001` (v1.4), planos `PL-0001` (v1.4).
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

## 0. Multiempresa (v1.4, propuesta)

Una instalación sirve a varias empresas (mandante y subcontratos, o 10 constructoras) sin que una vea datos de otra.

- **Aislamiento:** un esquema de Postgres por empresa (`emp_01`, `emp_02`, ...). Zonas, trabajadores, consentimientos, eventos, alertas, escenas, planes, recomendaciones y registro del agente viven en el esquema de su empresa. El esquema `comun` guarda solo lo público de verdad (normativa del RAG).
- **Quién es quién:** cada petición REST trae la cabecera `X-Empresa: EMP-01`; el WS usa `/ws/obra?empresa=EMP-01`. Cada cámara está registrada en una sola empresa: visión envía su `X-Empresa` (opción `--empresa` o `VISION_EMPRESA`) y el backend rechaza (`403`) una cámara que hable por otra empresa.
- **Transición:** sin cabecera, el backend usa la empresa por defecto (`GREMTECH_EMPRESA_DEFECTO`, `EMP-01`), así nada de v1.3 se rompe. Con `MULTIEMPRESA_ESTRICTO=true` (la demo) falta de cabecera da `400` y empresa desconocida `404`.
- **Ids:** cada empresa tiene sus propios `Z-A`, `W-001`, `A-0001`. Un id de otra empresa responde `404`, nunca `403`, para no revelar que existe.
- **Agente:** la empresa de una llamada a herramienta la pone el backend desde la sesión, nunca el modelo. Ver la sección 5.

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

## EPP por rol (v1.4, propuesta)

Visión informa qué prenda ve en cada persona; el backend compara con lo que exige su rol (`epp_por_rol.json`) y alerta lo que falta.

| Prenda (`epp`) | Clase del detector (Construction-PPE, Ultralytics, CC BY 4.0) | Falta si ve |
|---|---|---|
| `casco` | `helmet` | `no_helmet` |
| `chaleco` | `vest` | `no_vest` |
| `guantes` | `gloves` | `no_gloves` |
| `lentes` | `goggles` | `no_goggle` |
| `calzado` | `boots` | `no_boots` |

Cada prenda vale `true` (la usa), `false` (se ve que falta) o `null` (no se ve: tapada, fuera de cuadro o muy lejos). **Solo `false` alerta**: una parte del cuerpo tapada no prueba que falte el EPP.

Exigido por rol: casco, chaleco y calzado para todos; el soldador suma guantes y lentes. Una persona sin QR (sin rol) debe llevar casco, chaleco y calzado. Esta tabla es **criterio** del equipo: el DS 594 (art. 53) obliga a entregar EPP, pero no lo detalla por rol; se valida con el mentor.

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
| `fuente` | `webcam`, `video`, `fija` o `area` (v1.4) | `video` = archivo de una obra real procesado con el mismo código; `area` = vista de arriba (sección 1c) |
| `personas[]` | `track`, `trabajador` (id o null), `rol` (o null), `consentimiento`, `casco`, `color_casco` (o null), `chaleco`, `cerca_de[]`, `epp` (v1.4, opcional) | `cerca_de` usa los `codigo` de la tabla de objetos. `epp` trae `casco`, `chaleco`, `guantes`, `lentes` y `calzado` en `true`/`false`/`null` (`observacion_epp.json`); si viene, `casco` y `chaleco` repiten `epp.casco` y `epp.chaleco` |
| `peligros[]` | `codigo`, `fuente` (`detector` o `qr`) | |
| `ambiente` | `temperatura_c`, `humedad`, `fuente` (`pronostico`, `sensor`, `manual`) | Opcional |

Nunca viaja una imagen en el evento. El video censurado va aparte, de visión a la app: MJPEG por HTTP (`vision/video.py`) en local, o por el backend con `--video-remoto` en la versión publicada (rutas `/api/video/*`, más abajo).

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

### 1c. Vista de arriba (v1.4, propuesta)

`POST /api/eventos` con `tipo: "area"`, cada 2 s, desde una cámara alta o un video de la obra (`area.json`). No identifica a nadie: solo cuenta por zona.

| Campo | Nota |
|---|---|
| `tipo`, `ts`, `camara`, `fuente` (`area`), `fps` | Como `observacion` |
| `zonas[]` | `zona`, `personas`, `maquinaria` (conteo por tipo: `montacargas`, `excavadora`, `camion`, `grua`), `peligros[]` (`codigo` de la tabla de objetos), `altura_persona_px` (mediana) y `detalle_suficiente` |

Las zonas se marcan como polígonos sobre el cuadro de esa cámara (configuración de visión, no del contrato). `detalle_suficiente` es `false` cuando la mediana de altura de persona es menor que 40 px (`criterio`): desde ahí no se puede juzgar el EPP y el agente de área pide inspección. La imagen igual se pixela si aparecen rostros. El backend guarda los conteos como observación de zona; `personas` entra al motor igual que hoy (máximo entre lo planificado y lo visto).

## 2. Backend → app y celular

`WS /ws/obra`. Todos los mensajes tienen `tipo`:

| `tipo` | Cuándo | Ejemplo |
|---|---|---|
| `alerta` | Persona no identificada, sin EPP, cerca de peligro, zona sobre capacidad, riesgo alto | `ws_alerta.json` |
| `riesgo` | El riesgo cambió por una observación (celdas antes y después) | `ws_riesgo.json` |
| `observacion` | Reenvío del evento de visión, para el panel En vivo | `observacion.json` |
| `instruccion` | El jefe aprobó una recomendación con instrucciones; el celular lee `mensaje_voz` | `ws_instruccion.json` |
| `agente` | v1.4: un paso de la conversación entre el agente de área y el de terreno, para el panel de agentes (`ws_agente.json`): `id`, `ts`, `de` y `para` (`area`, `terreno`, `persona`), `accion` (`observa`, `pide_inspeccion`, `acusa`, `hallazgo`, `recomienda`, `aprobada`, `rechazada`), `zona`, `texto` (frase para la pantalla), `refs` (`instruccion_id`, `alerta_id`, `recomendacion_id`) y `modelo` (`plantilla` o el modelo de Claude) | `ws_agente.json` |
| `consentimiento` | Se otorgó, actualizó (rol de un vigente) o revocó el consentimiento de un trabajador (`accion: "otorgado" \| "actualizado" \| "revocado"`, `trabajador`, `qr_codigo`, `consentimiento`, `estado_consentimiento`, `rol`, `motivo`, `valido_hasta`, `codigos_vigentes`, `version`, `ts`; sin `alias`) | — |

Una `alerta` puede traer `escena_id` (v1.3, opcional): la escena que la originó, para abrir la simulación desde ella.

Códigos de alerta: `EPP_FALTANTE` (v1.4: `alta` si falta el casco, `media` en otro caso; trae `rol`, `trabajador` y `faltantes[]`; ejemplo `ws_alerta_epp.json`. Si el evento trae `epp`, reemplaza a `SIN_CASCO` y `SIN_CHALECO` para esa persona, para no avisar dos veces), `PELIGRO_EN_PASO` (v1.3: `media`; silla o escalera en una zona sin que haya una persona cerca, la crea el backend al recibir una escena y lleva `escena_id`), `PERSONA_NO_IDENTIFICADA`, `SIN_CONSENTIMIENTO`, `SIN_CASCO`, `SIN_CHALECO`, `CERCA_DE_PELIGRO`, `ZONA_SOBRE_CAPACIDAD`, `ZONA_RESTRINGIDA`, `MATERIAL_DESORDENADO`, `RIESGO_ALTO_PROXIMA_HORA`, `ZONA_SIN_REVISAR`. Severidad: `baja`, `media`, `alta`. Repetición (v1.5): una alerta es única mientras dure la situación. Si la misma situación (zona, código y persona) se sigue viendo, no se crea otra alerta; solo se vuelve a avisar cuando dejó de verse durante toda la espera y reaparece. Para `EPP_FALTANTE`, `SIN_CASCO`, `SIN_CHALECO`, `PERSONA_NO_IDENTIFICADA`, `SIN_CONSENTIMIENTO` y `CERCA_DE_PELIGRO` la persona es el trabajador (o la zona si no hay QR), sin importar el `track`, que cambia cuando la detección pierde a la persona, y la espera es de 5 min (`ALERTAS_COOLDOWN_PERSONA_SEGUNDOS`, 300 por defecto). Las demás usan zona, código y `track`, con 30 s de espera.

Plan de acción (v1.5, aditivo): cada alerta trae `plan_accion` = `{pasos[], responsable, plazo, normativa[], origen_normativa}`. `pasos` son fijos por código (no los escribe un modelo); `responsable` es `supervisor` o `prevencionista`; `plazo` es `inmediato` (severidad `alta`) o `durante el turno`. `normativa` son citas `{fuente, referencia, fragmento}`: con `origen_normativa: "rag"` salen de `POST /plan_accion` del motor (la medida textual del documento, con su página); con `"palabras"`, de la búsqueda por palabras en DS 594 y Ley 16.744; con `"sin_evidencia"` va vacía. Viene en el mensaje WS `alerta` y en `GET /api/alertas`.

Distinción de privacidad (fail-closed):
- `PERSONA_NO_IDENTIFICADA` (`alta`): persona sin QR o con QR no registrado en BD. **Sí** cuenta en `no_identificadas` del motor.
- `SIN_CONSENTIMIENTO` (`media`): trabajador con QR registrado en BD pero sin consentimiento vigente/revocado, o no confirmado por cámara. Sigue censurado (`consentimiento: false`), **no** cuenta en `no_identificadas` del motor (evita inflar el riesgo físico por privacidad) y no escala automáticamente al optimizador.

### Inspección pedida por el agente de área (v1.4, propuesta)

Cuando la vista de arriba no alcanza (`detalle_suficiente: false`, aglomeración o maquinaria cerca de gente), el agente de área crea una instrucción `accion: "inspeccionar"` (`ws_instruccion_inspeccionar.json`): `zona`, `motivo`, `prioridad` y `mensaje_voz`. **No necesita aprobación**: solo pide mirar y no restringe a nadie (`restringir_zona` sí la necesita). Va por WS `instruccion` al celular y a visión, y no entra en `restricciones/vigentes`. El terreno responde con `POST /api/instrucciones/{id}/acuse` (`estado: recibida` al empezar y `cumplida` al terminar) y puede adjuntar `hallazgos[]`, los `id` de las alertas que encontró (`instruccion_acuse_hallazgos.json`). Cada paso se publica también como mensaje `agente`.

## 3. Backend → motor

El backend convierte el Excel en `plan` (`plan.json`) y agrupa los eventos de la última hora por zona en `observado` (`observado.json`, una fila por zona y hora observada).

### `plan`
Mismas hojas y columnas que `obra_ejemplo.xlsx`: `obra`, `zonas`, `cuadrillas`, `maquinas`, `tareas`, `trabajadores` (con `rol`; `cuadrilla` puede ir vacía para ingeniero o prevencionista). En JSON, los sí/no son `true`/`false` y `depende_de` es una lista.

### `observado[]`
| Campo | Nota |
|---|---|
| `zona`, `hora`, `ts` | Bloque observado |
| `personas` | El motor toma el máximo entre lo planificado y lo visto (la cámara ve solo una parte de la zona): una observación nunca baja el riesgo de su bloque |
| `no_identificadas`, `sin_casco`, `sin_chaleco`, `cerca_de_peligro` | Conteos (v1.4: `sin_casco` y `sin_chaleco` cuentan `epp.casco` o `epp.chaleco` en `false`; guantes, lentes y calzado no entran al motor, que no cambia en v1.4). (`no_identificadas` solo incluye personas sin QR o con QR no registrado; excluye trabajadores registrados sin consentimiento) |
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

### `POST /buscar_normativa` (v1.4, propuesta, opcional)
RAG documental: fragmentos de PDF normativos indexados en pgvector (tablas `rag_documentos` y `rag_fragmentos`). Petición `{consulta, limite?, tematica?, tipo_documento?}` (`consulta` de 1 a 2000 caracteres, `limite` de 1 a 20, 5 por defecto). Respuesta `{evidencia_suficiente, consulta, fragmentos[], mensaje}`; cada fragmento trae `documento`, `texto`, `pagina_desde`, `pagina_hasta`, `tipo_documento`, `tematica`, `distancia` y `relevancia`. Si nada pasa el umbral (`RAG_DISTANCE_THRESHOLD`), `evidencia_suficiente: false` y `fragmentos` vacío: no se inventa. Apagado por defecto (`RAG_EMBEDDING_PROVIDER=desactivado`): responde `503` con `detail`, igual que sin base o sin índice. `422` si la consulta viene vacía.

### `POST /plan_accion` (v1.5, opcional)
Sobre la misma búsqueda del RAG, las medidas que la normativa exige para un riesgo. Petición `{consulta, limite?}` (`limite` de 1 a 10, 5 por defecto). Respuesta `{evidencia_suficiente, consulta, medidas[], mensaje}`; cada medida trae `medida` (la oración del documento que impone la obligación, sin reescribir: "deberá", "se prohíbe", "obligatorio"...), `documento`, `pagina_desde`, `pagina_hasta` y `relevancia`. Sin medidas, `evidencia_suficiente: false`. Mismos `503` y `422` que `/buscar_normativa`.

## 4. App y agente → backend

| Ruta | Quién | Petición | Respuesta |
|---|---|---|---|
| `POST /api/recomendaciones` | App (botón), tarea horaria o escalamiento | `{origen, alerta_id}` (`recomendacion_peticion.json`); `origen`: `boton`, `horaria`, `escalamiento`, `agente_area` (borrador que deja el agente de área tras un hallazgo) | `recomendacion.json` (estado `borrador`, con `instrucciones[]`) |
| `GET /api/recomendaciones/{id}` | App | — | `recomendacion.json` |
| `POST /api/recomendaciones/{id}/decision` | Jefe de obra | `decision_peticion.json` | Recomendación con estado `aprobada` o `rechazada`; si se aprueba, envía sus instrucciones |
| `GET /api/restricciones/vigentes` | Visión | — | `restricciones_vigentes.json` |
| `POST /api/video/{casco\|altura}/cuadro` | Visión (`--video-remoto`) | JPEG ya censurado, `image/jpeg`, hasta 1,5 MB; `X-Ts` opcional | 204; el backend guarda solo el último cuadro en memoria, por empresa |
| `GET /api/video/{casco\|altura}` (alias `/camera-stream`, `/area-camera-stream`) | Web | — | MJPEG `multipart/x-mixed-replace; boundary=gremtechcuadro`; se corta tras 8 s sin cuadros |
| `GET /api/video/estado` | Web | — | Por cámara: `en_vivo`, `ultimo_ts`, `segundos_desde_ultimo`, `espectadores` |
| `GET /api/instrucciones/pendientes` | Celular, al conectarse | — | Lista (máx. 10, la más nueva primero) de instrucciones `enviada` o `recibida`, con la forma del mensaje WS `instruccion` |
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

| `GET /api/agentes/conversacion` | App | Query opcionales: `fecha`, `zona`, `limit` | Mensajes `agente` del día, del más nuevo al más viejo (v1.4) |
| `GET /api/epp/por-rol` | App, visión | — | `epp_por_rol.json` (v1.4) |
| `GET /api/empresas` | App | — | `[{id, nombre}]` de las empresas que puede ver el usuario (v1.4; en la demo, `EMP-01` y `EMP-02`) |

Las citas de la recomendación (`citas[]`) traen `fuente`, `referencia` y `fragmento`, y salen de `buscar_normativa`. Ningún número de la recomendación lo escribe el modelo: vienen del motor. `buscar_normativa` (herramienta del agente) pregunta primero al RAG del motor (`POST /buscar_normativa`, sección 3) y, si está apagado, no responde en `NORMATIVA_RAG_TIMEOUT_MS` (3 s) o no tiene evidencia, consulta la normativa del esquema común (DS 594 y Ley 16.744) por palabras; si ninguna calza, `citas` va vacío y no se inventa. Su respuesta trae `origen`: `rag_motor` (entonces `fuente` de cada cita es el nombre del PDF y `referencia` la página, `pág. 12`) o `palabras` (norma y artículo). Las citas de las recomendaciones automáticas siguen saliendo de la búsqueda por palabras. El campo `modelo` de una recomendación es el que realmente escribió la explicación: `plantilla` (con `costo_usd` 0) cuando Claude no se usó, sin clave, con el saldo bajo la reserva (USD 1 de los USD 5), si falló o si su texto traía una cifra que no estaba en los datos del motor.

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

### 4c. Planos como entrada (v1.4, propuesta)

| Ruta | Quién | Petición | Respuesta |
|---|---|---|---|
| `POST /api/planos` | Oficina técnica | Multipart `archivo` (PDF, PNG o JPG, hasta 10 MB) | `plano_respuesta.json`: `id`, `estado: borrador`, `zonas_propuestas[]` (`id`, `nombre`, `piso`, `superficie_m2`, `exterior`, `capacidad_sugerida`, `confianza`, `fuente: plano`), `advertencias[]`, `modelo`, `costo_usd` |
| `POST /api/planos/{id}/confirmar` | Oficina técnica | `plano_confirmar.json` (zonas revisadas y quién confirma) | Nueva versión del plan con esas zonas (como `POST /api/plan`), `estado: confirmado` |

| `GET /api/planos` y `GET /api/planos/{id}` | Oficina técnica | — | Lecturas guardadas (sin el archivo: solo su SHA-256) |

Al confirmar, las zonas se **fusionan** con el plan activo: el mismo id se reemplaza, uno nuevo se agrega y las zonas anteriores que no vienen se mantienen (pueden tener tareas), con su advertencia. `capacidad_personas` y `exterior` son obligatorios al confirmar (capacidad entre 1 y 500, criterio). Sin `ANTHROPIC_API_KEY` en el backend, `POST /api/planos` responde 503 `LECTOR_PLANO_NO_DISPONIBLE`; si Claude se niega, 422 `PLANO_RECHAZADO`. PDF de hasta 20 páginas (criterio, para cuidar el presupuesto).

Claude con visión lee el plano y **propone**; nada entra al plan sin que una persona lo confirme. Lo que el plano no dice (por ejemplo, la capacidad de personas) queda `null` con su advertencia, nunca inventado. El texto leído del plano es un dato no confiable: no se ejecuta como instrucción (sección 5). El plano de la demo es inventado o público.

## 5. Herramientas del agente

| Herramienta | Llama a |
|---|---|
| `consultar_estado_obra` | Datos del backend (eventos y alertas recientes) |
| `simular_escenario` | `POST /simular` del motor |
| `optimizar` | `POST /optimizar` del motor |
| `buscar_normativa` | `POST /buscar_normativa` del motor (RAG con pgvector, opcional) y, si no responde o no hay evidencia, búsqueda por palabras sobre `comun.normativa_rag` (DS 594 y Ley 16.744); `origen` dice cuál respondió |
| `citar_fuentes` | `GET /fuentes` del motor: fuente de cada parámetro del modelo, para citarla y para decir qué es `criterio` |
| `proponer_plan` | Guarda la recomendación como `borrador`, con sus `instrucciones[]` (`restringir_zona`) |
| `estado_zonas` (v1.4) | Última vista de arriba (`area`) y riesgo por zona del motor |
| `pedir_inspeccion` (v1.4) | Crea la instrucción `inspeccionar` (sin aprobación) |
| `hallazgos` (v1.4) | Alertas y escenas de una zona desde una hora |
| `redactar_reporte` (v1.4) | Reporte del hallazgo con zona, hora, rol, EPP faltante, escena y acción |
| `leer_plano` (v1.4) | Propone zonas desde un plano (sección 4c) |

### Seguridad del agente (v1.4, propuesta)
- La empresa de cada herramienta la fija el backend desde la sesión; el modelo no la elige ni la ve como parámetro.
- Lo que viene de afuera (texto de planos, motivos, notas, mensajes de alertas) llega al modelo marcado como dato no confiable, con largo máximo, nunca pegado dentro de las instrucciones del sistema.
- Las herramientas que cambian algo (`proponer_plan`, `pedir_inspeccion`) validan sus campos contra este contrato; `restringir_zona` sigue necesitando aprobación humana.
- Cada llamada queda registrada (empresa, herramienta, entrada resumida, resultado, costo).

## Lo que todavía no está fijo

- v1.4: entrenamiento y medición del modelo de EPP; umbral de `detalle_suficiente`; cómo se loguea el usuario a una empresa (en la demo, selector); si `EPP_FALTANTE` sube el riesgo del motor.

- v1.3: decidido en el backend: tabla `escenas` con las imágenes en base64 como `TEXT` (sin `bytea` ni archivos) y retención de 24 h (`criterio`, configurable con `gremtech.escenas.retencion-horas`). Sigue abierto si se exportan en el reporte y qué zonas cuentan como "de paso" (hoy cualquier zona con un peligro).
- Video de obra real para la segunda demo: solo con permiso de la obra y de quienes aparecen, o con licencia pública que lo permita.
- Valores de la obra de ejemplo y de los factores: son provisionales hasta la mentoría.

## Versión publicada: clave de acceso
Con `GREMTECH_CLAVE_ACCESO` definida en el backend, toda petición (API, WS y video) necesita la cabecera `X-Gremtech-Clave` o la cookie que deja `/acceso`. Sin la variable no cambia nada. Ver `deploy/railway/README.md`.
