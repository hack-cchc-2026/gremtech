package cl.gremtech.backend;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import cl.gremtech.backend.riesgo.MotorClient;
import cl.gremtech.backend.trabajador.TrabajadorEntity;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integracion de EPP por rol, eventos de area, instruccion inspeccionar sin aprobacion,
 * acuse con hallazgos y conversacion entre agentes (contrato v1.4).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EppAreaInspeccionIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MotorClient motorClient;

    @Autowired
    private EmpresaRegistryService empresaRegistryService;

    @Autowired
    private TrabajadorRepository trabajadorRepository;

    // ---- 1. GET /api/epp/por-rol ----

    @Test
    void getEppPorRol_cumpleContratoYCriterioDs594() throws Exception {
        mockMvc.perform(get("/api/epp/por-rol")
                        .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tipo", is("criterio")))
                .andExpect(jsonPath("$.aviso", containsString("DS 594")))
                .andExpect(jsonPath("$.aviso", containsString("53")))
                .andExpect(jsonPath("$.base", contains("casco", "chaleco", "calzado")))
                .andExpect(jsonPath("$.sin_rol", contains("casco", "chaleco", "calzado")))
                .andExpect(jsonPath("$.por_rol.soldador",
                        contains("casco", "chaleco", "calzado", "guantes", "lentes")))
                .andExpect(jsonPath("$.por_rol.constructor", contains("casco", "chaleco", "calzado")))
                .andExpect(jsonPath("$.por_rol.operador_maquinaria", contains("casco", "chaleco", "calzado")))
                .andExpect(jsonPath("$.por_rol.ingeniero", contains("casco", "chaleco", "calzado")))
                .andExpect(jsonPath("$.por_rol.prevencionista", contains("casco", "chaleco", "calzado")))
                .andExpect(jsonPath("$.por_rol.supervisor", contains("casco", "chaleco", "calzado")));
    }

    // ---- 2. EPP_FALTANTE con docs/ejemplos/observacion_epp.json ----

    @Test
    void eppFaltante_conEjemploObservacionEpp_emitePorRolSinDuplicarLegacyYRechazaTodoNull() throws Exception {
        TenantInfo emp01 = empresaRegistryService.buscarPorId("EMP-01").orElseThrow();
        TenantContext.runWithTenant(emp01, () -> {
            TrabajadorEntity w002 = trabajadorRepository.findById("W-002").orElse(null);
            if (w002 == null) {
                OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
                w002 = new TrabajadorEntity();
                w002.setId("W-002");
                w002.setAlias("Trabajador B");
                w002.setRol("soldador");
                w002.setCuadrilla("C-ENF");
                w002.setConsentimiento(true);
                w002.setCreadoEn(ahora);
                w002.setActualizadoEn(ahora);
                trabajadorRepository.save(w002);
            }
            assertThat(w002.getRol()).isEqualTo("soldador");
        });

        ColaWs ws = conectarWs("cliente=web&rol=supervisor&empresa=EMP-01");
        try {
            esperarSesionWs("EMP-01");

            // Usar fecha distinta (2026-12-21) para no pisar Z-C#11 de area.json (2026-12-19) en MotorClient
            ObjectNode payload = (ObjectNode) leerEjemploJson("observacion_epp.json");
            payload.put("ts", "2026-12-21T11:52:10.300-03:00");

            MvcResult res = mockMvc.perform(post("/api/eventos")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload.toString()))
                    .andExpect(status().isCreated())
                    .andReturn();

            JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString());
            JsonNode alertas = body.path("alertas");
            assertThat(alertas.isArray()).isTrue();

            List<JsonNode> eppAlertas = new ArrayList<>();
            for (JsonNode a : alertas) {
                String codigo = a.path("codigo").asString();
                assertThat(codigo).isNotIn("SIN_CASCO", "SIN_CHALECO");
                if ("EPP_FALTANTE".equals(codigo)) {
                    eppAlertas.add(a);
                }
            }
            assertThat(eppAlertas).hasSize(2);

            JsonNode alertaSoldador = eppAlertas.stream()
                    .filter(a -> "W-002".equals(a.path("trabajador").asString()))
                    .findFirst()
                    .orElseThrow();
            assertThat(alertaSoldador.path("severidad").asString()).isEqualTo("media");
            assertThat(alertaSoldador.path("rol").asString()).isEqualTo("soldador");
            assertThat(listaTexto(alertaSoldador.path("faltantes"))).containsExactly("guantes");

            JsonNode alertaSinQr = eppAlertas.stream()
                    .filter(a -> !a.hasNonNull("trabajador"))
                    .findFirst()
                    .orElseThrow();
            assertThat(alertaSinQr.path("severidad").asString()).isEqualTo("alta");
            assertThat(listaTexto(alertaSinQr.path("faltantes"))).containsExactly("casco");

            // Verificar recepcion por WS sin duplicar SIN_CASCO ni SIN_CHALECO
            JsonNode wsSoldador = ws.esperar(
                    n -> "alerta".equals(n.path("tipo").asString())
                            && "EPP_FALTANTE".equals(n.path("codigo").asString())
                            && "W-002".equals(n.path("trabajador").asString()),
                    Duration.ofSeconds(4)
            );
            assertThat(listaTexto(wsSoldador.path("faltantes"))).containsExactly("guantes");
            assertThat(wsSoldador.path("severidad").asString()).isEqualTo("media");
            assertThat(wsSoldador.path("rol").asString()).isEqualTo("soldador");

            JsonNode wsSinQr = ws.esperar(
                    n -> "alerta".equals(n.path("tipo").asString())
                            && "EPP_FALTANTE".equals(n.path("codigo").asString())
                            && !n.hasNonNull("trabajador"),
                    Duration.ofSeconds(4)
            );
            assertThat(listaTexto(wsSinQr.path("faltantes"))).containsExactly("casco");
            assertThat(wsSinQr.path("severidad").asString()).isEqualTo("alta");

            ws.drenar(Duration.ofMillis(250));
            assertThat(ws.historial())
                    .noneMatch(n -> "alerta".equals(n.path("tipo").asString())
                            && List.of("SIN_CASCO", "SIN_CHALECO").contains(n.path("codigo").asString()));

            // Persona con todos los EPP en null (incluyendo casco y chaleco raiz en null): 0 alertas EPP_FALTANTE
            ObjectNode todoNull = crearEventoEpp(
                    "cam-01",
                    "Z-D",
                    "2026-12-21T14:10:00.000-03:00",
                    99,
                    "W-002",
                    "soldador",
                    true,
                    null,
                    null,
                    null,
                    null,
                    null
            );

            MvcResult nullRes = mockMvc.perform(post("/api/eventos")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(todoNull.toString()))
                    .andExpect(status().isCreated())
                    .andReturn();

            JsonNode nullAlertas = objectMapper.readTree(nullRes.getResponse().getContentAsString()).path("alertas");
            assertThat(nullAlertas.valueStream()
                    .filter(a -> List.of("EPP_FALTANTE", "SIN_CASCO", "SIN_CHALECO").contains(a.path("codigo").asString()))
                    .toList()).isEmpty();
        } finally {
            ws.cerrar();
        }
    }

    @Test
    void eppFaltante_cooldownCincoMinutosPorTrabajadorYPorZonaSinQr() throws Exception {
        // Aislar en EMP-02 con cam-b-01 para no chocar con cooldowns de EMP-01
        TenantInfo emp02 = empresaRegistryService.buscarPorId("EMP-02").orElseThrow();
        TenantContext.runWithTenant(emp02, () -> {
            if (!trabajadorRepository.existsById("W-602")) {
                OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
                TrabajadorEntity soldador = new TrabajadorEntity();
                soldador.setId("W-602");
                soldador.setAlias("Soldador EMP-02");
                soldador.setRol("soldador");
                soldador.setConsentimiento(true);
                soldador.setCreadoEn(ahora);
                soldador.setActualizadoEn(ahora);
                trabajadorRepository.save(soldador);
            }
        });

        // Mismo trabajador con distinto track: t0 emite, +40 s no duplica, +360 s emite de nuevo
        JsonNode r1 = postEvento("EMP-02", crearEventoEpp(
                "cam-b-01", "Z-A", "2026-12-20T12:00:00.000-03:00",
                201, "W-602", "soldador", true, true, true, false, null, true));
        assertThat(contarCodigo(r1.path("alertas"), "EPP_FALTANTE")).isEqualTo(1);

        JsonNode r2 = postEvento("EMP-02", crearEventoEpp(
                "cam-b-01", "Z-A", "2026-12-20T12:00:40.000-03:00",
                202, "W-602", "soldador", true, true, true, false, null, true));
        assertThat(contarCodigo(r2.path("alertas"), "EPP_FALTANTE")).isZero();

        JsonNode r3 = postEvento("EMP-02", crearEventoEpp(
                "cam-b-01", "Z-A", "2026-12-20T12:06:00.000-03:00",
                203, "W-602", "soldador", true, true, true, false, null, true));
        assertThat(contarCodigo(r3.path("alertas"), "EPP_FALTANTE")).isEqualTo(1);

        // Persona sin QR en misma zona con distinto track: t0 emite, +40 s no duplica, +360 s emite de nuevo
        JsonNode s1 = postEvento("EMP-02", crearEventoEpp(
                "cam-b-01", "Z-B", "2026-12-20T12:00:00.000-03:00",
                301, null, null, false, false, true, null, null, null));
        assertThat(contarCodigo(s1.path("alertas"), "EPP_FALTANTE")).isEqualTo(1);

        JsonNode s2 = postEvento("EMP-02", crearEventoEpp(
                "cam-b-01", "Z-B", "2026-12-20T12:00:40.000-03:00",
                302, null, null, false, false, true, null, null, null));
        assertThat(contarCodigo(s2.path("alertas"), "EPP_FALTANTE")).isZero();

        JsonNode s3 = postEvento("EMP-02", crearEventoEpp(
                "cam-b-01", "Z-B", "2026-12-20T12:06:00.000-03:00",
                303, null, null, false, false, true, null, null, null));
        assertThat(contarCodigo(s3.path("alertas"), "EPP_FALTANTE")).isEqualTo(1);
    }

    // ---- 3. tipo: "area" con docs/ejemplos/area.json ----

    @Test
    void eventoArea_conEjemploArea_guardaBroadcasteaAlertaYAlimentaMotorClient() throws Exception {
        ColaWs ws = conectarWs("cliente=web&rol=supervisor&empresa=EMP-01");
        try {
            esperarSesionWs("EMP-01");

            String areaJson = leerEjemploTexto("area.json");
            MvcResult res = mockMvc.perform(post("/api/eventos")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(areaJson))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.ok", is(true)))
                    .andExpect(jsonPath("$.tipo", is("area")))
                    .andExpect(jsonPath("$.zonas_procesadas", is(2)))
                    .andReturn();

            JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString());
            assertThat(body.path("alertas").valueStream()
                    .anyMatch(a -> "MATERIAL_DESORDENADO".equals(a.path("codigo").asString())
                            && "Z-C".equals(a.path("zona").asString())))
                    .isTrue();

            // WS recibe mensaje tipo "area" con Z-A (detalle_suficiente=true) y Z-C (detalle_suficiente=false)
            JsonNode wsArea = ws.esperar(n -> "area".equals(n.path("tipo").asString()), Duration.ofSeconds(4));
            JsonNode wsZA = buscarPorZona(wsArea.path("zonas"), "Z-A");
            JsonNode wsZC = buscarPorZona(wsArea.path("zonas"), "Z-C");
            assertThat(wsZA).isNotNull();
            assertThat(wsZC).isNotNull();
            assertThat(wsZA.path("detalle_suficiente").asBoolean()).isTrue();
            assertThat(wsZC.path("detalle_suficiente").asBoolean()).isFalse();

            // WS recibe alerta MATERIAL_DESORDENADO para Z-C
            JsonNode wsAlerta = ws.esperar(
                    n -> "alerta".equals(n.path("tipo").asString())
                            && "MATERIAL_DESORDENADO".equals(n.path("codigo").asString())
                            && "Z-C".equals(n.path("zona").asString()),
                    Duration.ofSeconds(4)
            );
            assertThat(wsAlerta.path("severidad").asString()).isEqualTo("media");

            // GET /api/eventos/area devuelve ultimas observaciones por zona
            MvcResult getAreaRes = mockMvc.perform(get("/api/eventos/area")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode listaArea = objectMapper.readTree(getAreaRes.getResponse().getContentAsString());
            JsonNode areaZA = buscarPorZona(listaArea, "Z-A");
            JsonNode areaZC = buscarPorZona(listaArea, "Z-C");
            assertThat(areaZA).isNotNull();
            assertThat(areaZA.path("personas").asInt()).isEqualTo(3);
            assertThat(areaZA.path("maquinaria").path("excavadora").asInt()).isEqualTo(1);
            assertThat(areaZA.path("peligros")).isEmpty();
            assertThat(areaZA.path("altura_persona_px").asDouble()).isEqualTo(64.0);
            assertThat(areaZA.path("detalle_suficiente").asBoolean()).isTrue();

            assertThat(areaZC).isNotNull();
            assertThat(areaZC.path("personas").asInt()).isEqualTo(4);
            assertThat(areaZC.path("maquinaria").path("montacargas").asInt()).isEqualTo(1);
            assertThat(listaTexto(areaZC.path("peligros"))).containsExactly("material_desordenado");
            assertThat(areaZC.path("altura_persona_px").asDouble()).isEqualTo(21.0);
            assertThat(areaZC.path("detalle_suficiente").asBoolean()).isFalse();

            // MotorClient.construirObservado("2026-12-19") incluye filas Z-A y Z-C
            TenantInfo emp01 = empresaRegistryService.buscarPorId("EMP-01").orElseThrow();
            List<Map<String, Object>> observado = TenantContext.callWithTenant(
                    emp01,
                    () -> motorClient.construirObservado("2026-12-19")
            );
            Map<String, Object> obsZA = observado.stream()
                    .filter(m -> "Z-A".equals(m.get("zona")) && Integer.valueOf(11).equals(m.get("hora")))
                    .findFirst()
                    .orElseThrow();
            Map<String, Object> obsZC = observado.stream()
                    .filter(m -> "Z-C".equals(m.get("zona")) && Integer.valueOf(11).equals(m.get("hora")))
                    .findFirst()
                    .orElseThrow();
            assertThat(obsZA.get("personas")).isEqualTo(3);
            assertThat(obsZC.get("personas")).isEqualTo(4);
            assertThat((List<?>) obsZC.get("peligros")).isEqualTo(List.of("material_desordenado"));
        } finally {
            ws.cerrar();
        }
    }

    @Test
    void eventoArea_validacion400_siZonasVaciaOZonaInexistente() throws Exception {
        ObjectNode vacia = objectMapper.createObjectNode();
        vacia.put("tipo", "area");
        vacia.put("ts", "2026-12-19T11:55:00.000-03:00");
        vacia.put("camara", "cam-area");
        vacia.put("fuente", "area");
        vacia.putArray("zonas");

        mockMvc.perform(post("/api/eventos")
                        .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(vacia.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("zonas")));

        ObjectNode inexistente = objectMapper.createObjectNode();
        inexistente.put("tipo", "area");
        inexistente.put("ts", "2026-12-19T11:55:00.000-03:00");
        inexistente.put("camara", "cam-area");
        inexistente.put("fuente", "area");
        ObjectNode z = inexistente.putArray("zonas").addObject();
        z.put("zona", "Z-NOEXISTE");
        z.put("personas", 2);

        mockMvc.perform(post("/api/eventos")
                        .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(inexistente.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("zonas[0].zona")));
    }

    // ---- 4. Instruccion inspeccionar sin aprobacion + acuse hallazgos + conversacion ----

    @Test
    void instruccionInspeccionar_acuseConHallazgosYConversacionAgentes() throws Exception {
        ColaWs ws = conectarWs("cliente=web&rol=supervisor&empresa=EMP-01");
        try {
            esperarSesionWs("EMP-01");

            // Publicar un mensaje en otra zona para confirmar luego filtro ?zona=Z-C
            ObjectNode msgOtraZona = objectMapper.createObjectNode();
            msgOtraZona.put("de", "area");
            msgOtraZona.put("para", "terreno");
            msgOtraZona.put("accion", "observa");
            msgOtraZona.put("zona", "Z-A");
            msgOtraZona.put("texto", "Observacion de control en Z-A");
            mockMvc.perform(post("/api/agentes/conversacion")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(msgOtraZona.toString()))
                    .andExpect(status().isCreated());

            String motivo = "4 personas y un montacargas en Z-C; desde arriba no se distingue el EPP";
            ObjectNode reqInspeccion = objectMapper.createObjectNode();
            reqInspeccion.put("zona", "Z-C");
            reqInspeccion.put("motivo", motivo);
            reqInspeccion.put("prioridad", "alta");

            MvcResult createRes = mockMvc.perform(post("/api/instrucciones/inspeccionar")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(reqInspeccion.toString()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id", matchesPattern("I-\\d{4,}")))
                    .andExpect(jsonPath("$.accion", is("inspeccionar")))
                    .andExpect(jsonPath("$.estado", is("enviada")))
                    .andExpect(jsonPath("$.recomendacion_id", nullValue()))
                    .andExpect(jsonPath("$.origen", is("agente_area")))
                    .andExpect(jsonPath("$.mensaje_voz").isNotEmpty())
                    .andReturn();

            JsonNode creada = objectMapper.readTree(createRes.getResponse().getContentAsString());
            String instId = creada.path("id").asString();

            // El celular que abre la página después del pedido la recupera.
            mockMvc.perform(get("/api/instrucciones/pendientes")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id", is(instId)))
                    .andExpect(jsonPath("$[0].tipo", is("instruccion")))
                    .andExpect(jsonPath("$[0].accion", is("inspeccionar")))
                    .andExpect(jsonPath("$[0].mensaje_voz").isNotEmpty());
            mockMvc.perform(get("/api/instrucciones/pendientes")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-02"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[?(@.id == '" + instId + "')]").isEmpty());
            assertThat(creada.path("mensaje_voz").asString()).isNotBlank();

            // WS recibe instruccion (inspeccionar) y agente (pide_inspeccion)
            JsonNode wsInst = ws.esperar(
                    n -> "instruccion".equals(n.path("tipo").asString())
                            && instId.equals(n.path("id").asString())
                            && "inspeccionar".equals(n.path("accion").asString()),
                    Duration.ofSeconds(4)
            );
            assertThat(wsInst.path("estado").asString()).isEqualTo("enviada");
            assertThat(wsInst.path("recomendacion_id").isNull()).isTrue();

            JsonNode wsPide = ws.esperar(
                    n -> "agente".equals(n.path("tipo").asString())
                            && "pide_inspeccion".equals(n.path("accion").asString())
                            && instId.equals(n.path("refs").path("instruccion_id").asString()),
                    Duration.ofSeconds(4)
            );
            assertThat(wsPide.path("de").asString()).isEqualTo("area");
            assertThat(wsPide.path("para").asString()).isEqualTo("terreno");
            assertThat(wsPide.path("zona").asString()).isEqualTo("Z-C");

            // GET /api/restricciones/vigentes NO incluye la inspeccion
            MvcResult restRes = mockMvc.perform(get("/api/restricciones/vigentes")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode restricciones = objectMapper.readTree(restRes.getResponse().getContentAsString())
                    .path("restricciones");
            assertThat(restricciones.valueStream()
                    .noneMatch(r -> motivo.equals(r.path("motivo").asString())
                            || "agente_area".equals(r.path("origen").asString())
                            || instId.equals(r.path("id").asString())))
                    .isTrue();

            // Acuse con hallazgos usando docs/ejemplos/instruccion_acuse_hallazgos.json
            String acuseJson = leerEjemploTexto("instruccion_acuse_hallazgos.json");
            mockMvc.perform(post("/api/instrucciones/" + instId + "/acuse")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(acuseJson))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estado", is("cumplida")))
                    .andExpect(jsonPath("$.hallazgos", contains("A-0004")));

            // WS recibe agente hallazgo
            JsonNode wsHallazgo = ws.esperar(
                    n -> "agente".equals(n.path("tipo").asString())
                            && "hallazgo".equals(n.path("accion").asString())
                            && instId.equals(n.path("refs").path("instruccion_id").asString()),
                    Duration.ofSeconds(4)
            );
            assertThat(wsHallazgo.path("de").asString()).isEqualTo("terreno");
            assertThat(wsHallazgo.path("para").asString()).isEqualTo("area");
            assertThat(wsHallazgo.path("refs").path("alerta_id").asString()).isEqualTo("A-0004");

            // GET /api/agentes/conversacion ordenado del mas nuevo al mas viejo (hallazgo antes que pide_inspeccion)
            MvcResult convRes = mockMvc.perform(get("/api/agentes/conversacion")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode conversacion = objectMapper.readTree(convRes.getResponse().getContentAsString());
            int idxHallazgo = -1;
            int idxPide = -1;
            for (int i = 0; i < conversacion.size(); i++) {
                JsonNode m = conversacion.get(i);
                if (instId.equals(m.path("refs").path("instruccion_id").asString())) {
                    if ("hallazgo".equals(m.path("accion").asString()) && idxHallazgo < 0) {
                        idxHallazgo = i;
                    }
                    if ("pide_inspeccion".equals(m.path("accion").asString()) && idxPide < 0) {
                        idxPide = i;
                    }
                }
            }
            assertThat(idxHallazgo).isGreaterThanOrEqualTo(0);
            assertThat(idxPide).isGreaterThan(idxHallazgo);

            // Fecha invalida -> 400
            mockMvc.perform(get("/api/agentes/conversacion")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                            .param("fecha", "invalida"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                    .andExpect(jsonPath("$.errores[*].campo", hasItem("fecha")));

            // Filtro por zona Z-C
            mockMvc.perform(get("/api/agentes/conversacion")
                            .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                            .param("zona", "Z-C"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].zona", not(hasItem("Z-A"))))
                    .andExpect(jsonPath("$[*].refs.instruccion_id", hasItem(instId)));
        } finally {
            ws.cerrar();
        }
    }

    // ---- ayudas ----

    private JsonNode postEvento(String empresaId, ObjectNode payload) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/eventos")
                        .header(ContratoConstantes.HEADER_EMPRESA, empresaId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.toString()))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private ObjectNode crearEventoEpp(
            String camara,
            String zona,
            String ts,
            int track,
            String trabajador,
            String rol,
            boolean consentimiento,
            Boolean casco,
            Boolean chaleco,
            Boolean guantes,
            Boolean lentes,
            Boolean calzado
    ) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("tipo", "observacion");
        root.put("ts", ts);
        root.put("camara", camara);
        root.put("fuente", "webcam");
        root.put("zona", zona);
        root.put("fps", 8.0);

        ObjectNode p = root.putArray("personas").addObject();
        p.put("track", track);
        if (trabajador == null) {
            p.putNull("trabajador");
        } else {
            p.put("trabajador", trabajador);
        }
        if (rol == null) {
            p.putNull("rol");
        } else {
            p.put("rol", rol);
        }
        p.put("consentimiento", consentimiento);
        putNullableBoolean(p, "casco", casco);
        p.putNull("color_casco");
        putNullableBoolean(p, "chaleco", chaleco);
        p.putArray("cerca_de");

        ObjectNode epp = p.putObject("epp");
        putNullableBoolean(epp, "casco", casco);
        putNullableBoolean(epp, "chaleco", chaleco);
        putNullableBoolean(epp, "guantes", guantes);
        putNullableBoolean(epp, "lentes", lentes);
        putNullableBoolean(epp, "calzado", calzado);

        root.putArray("peligros");
        root.putNull("ambiente");
        return root;
    }

    private void putNullableBoolean(ObjectNode node, String field, Boolean value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    private long contarCodigo(JsonNode alertas, String codigo) {
        return alertas.valueStream()
                .filter(a -> codigo.equals(a.path("codigo").asString()))
                .count();
    }

    private JsonNode buscarPorZona(JsonNode array, String zona) {
        for (JsonNode item : array) {
            if (zona.equals(item.path("zona").asString())) {
                return item;
            }
        }
        return null;
    }

    private List<String> listaTexto(JsonNode arrayNode) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : arrayNode) {
            out.add(n.asString());
        }
        return out;
    }

    private JsonNode leerEjemploJson(String archivo) throws IOException {
        return objectMapper.readTree(leerEjemploTexto(archivo));
    }

    private String leerEjemploTexto(String archivo) throws IOException {
        Path a = Path.of("..", "docs", "ejemplos", archivo);
        Path ruta = Files.exists(a) ? a : Path.of("docs", "ejemplos", archivo);
        return Files.readString(ruta, StandardCharsets.UTF_8);
    }

    private void esperarSesionWs(String empresaId) throws Exception {
        long limite = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < limite) {
            JsonNode estado = objectMapper.readTree(mockMvc.perform(get("/api/ws/estado")
                            .header(ContratoConstantes.HEADER_EMPRESA, empresaId))
                    .andReturn().getResponse().getContentAsString());
            if (estado.path("sesiones_activas").asInt(0) >= 1) {
                return;
            }
            Thread.sleep(40);
        }
        throw new AssertionError("El servidor no registro la sesion WS para " + empresaId);
    }

    private ColaWs conectarWs(String query) throws Exception {
        ColaWs cola = new ColaWs(objectMapper);
        WebSocket ws = HttpClient.newHttpClient().newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(URI.create("ws://localhost:" + port + "/ws/obra?" + query), cola)
                .get(5, TimeUnit.SECONDS);
        cola.ws = ws;
        return cola;
    }

    private static final class ColaWs implements WebSocket.Listener {

        private final ObjectMapper mapper;
        private final BlockingQueue<String> cola = new LinkedBlockingQueue<>();
        private final CopyOnWriteArrayList<JsonNode> historial = new CopyOnWriteArrayList<>();
        private final StringBuilder fragmento = new StringBuilder();
        private volatile WebSocket ws;

        private ColaWs(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        JsonNode esperar(Predicate<JsonNode> predicado, Duration espera) throws Exception {
            for (JsonNode existente : historial) {
                if (predicado.test(existente)) {
                    return existente;
                }
            }
            long limite = System.nanoTime() + espera.toNanos();
            while (true) {
                long resto = limite - System.nanoTime();
                String raw = resto > 0 ? cola.poll(resto, TimeUnit.NANOSECONDS) : null;
                if (raw == null) {
                    throw new AssertionError("No llego el mensaje WS esperado en " + espera);
                }
                JsonNode n = mapper.readTree(raw);
                historial.add(n);
                if (predicado.test(n)) {
                    return n;
                }
            }
        }

        void drenar(Duration espera) throws Exception {
            long limite = System.nanoTime() + espera.toNanos();
            while (true) {
                long resto = limite - System.nanoTime();
                String raw = resto > 0 ? cola.poll(resto, TimeUnit.NANOSECONDS) : null;
                if (raw == null) {
                    return;
                }
                historial.add(mapper.readTree(raw));
            }
        }

        List<JsonNode> historial() {
            return List.copyOf(historial);
        }

        void cerrar() {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "fin").get(2, TimeUnit.SECONDS);
            } catch (Exception ignorada) {
                ws.abort();
            }
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            fragmento.append(data);
            if (last) {
                cola.offer(fragmento.toString());
                fragmento.setLength(0);
            }
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }
    }
}
