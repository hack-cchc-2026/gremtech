package cl.gremtech.backend;

import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import cl.gremtech.backend.seguridad.AuditoriaHerramientaService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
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
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:gremtech_aislamiento;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "gremtech.test.context=multiempresa-aislamiento"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MultiempresaAislamientoIntegrationTest {

    private static final String HEADER_EMPRESA = "X-Empresa";
    private static final String EMP_01 = "EMP-01";
    private static final String EMP_02 = "EMP-02";
    private static final String EMP_99 = "EMP-99";
    private static final Path DOCS_DIR = resolveDocsDir();
    private static final Path EJEMPLOS_DIR = DOCS_DIR.resolve("ejemplos");

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EmpresaRegistryService empresaRegistryService;

    @Autowired
    private AuditoriaHerramientaService auditoriaHerramientaService;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final List<TestWsClient> openedClients = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        for (TestWsClient client : openedClients) {
            client.closeQuietly();
        }
        openedClients.clear();
        esperarSinSesionesWs(EMP_01, 2500);
        esperarSinSesionesWs(EMP_02, 2500);
    }

    @Test
    @Order(1)
    void aislamientoRestTotal_emp01VsEmp02() throws Exception {
        // ---- Trabajadores ----
        JsonNode trabajadoresAInicial = getJson("/api/trabajadores", EMP_01);
        List<String> idsA = extractFieldList(trabajadoresAInicial, "id");
        assertThat(idsA).contains("W-001", "W-002", "W-003", "W-004", "W-005");
        String aliasW001A = findByField(trabajadoresAInicial, "id", "W-001").path("alias").asString();
        assertThat(aliasW001A).isNotBlank();

        JsonNode trabajadoresBInicial = getJson("/api/trabajadores", EMP_02);
        List<String> idsBInicial = extractFieldList(trabajadoresBInicial, "id");
        assertThat(idsBInicial).doesNotContain("W-001", "W-002", "W-003", "W-004", "W-005");

        mockMvc.perform(get("/api/trabajadores/W-001").header(HEADER_EMPRESA, EMP_02))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/trabajadores")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "id": "W-501",
                                  "alias": "Trabajador B Quinientos Uno",
                                  "rol": "constructor",
                                  "cuadrilla": "C-B1"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("W-501"));

        JsonNode trabajadoresATrasW501 = getJson("/api/trabajadores", EMP_01);
        assertThat(extractFieldList(trabajadoresATrasW501, "id")).doesNotContain("W-501");

        mockMvc.perform(get("/api/trabajadores/W-501").header(HEADER_EMPRESA, EMP_01))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/trabajadores")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "id": "W-001",
                                  "alias": "Trabajador B Uno",
                                  "rol": "soldador",
                                  "cuadrilla": "C-B1"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("W-001"))
                .andExpect(jsonPath("$.alias").value("Trabajador B Uno"));

        mockMvc.perform(get("/api/trabajadores/W-001").header(HEADER_EMPRESA, EMP_01))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alias").value(aliasW001A));

        mockMvc.perform(get("/api/trabajadores/W-001").header(HEADER_EMPRESA, EMP_02))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alias").value("Trabajador B Uno"));

        // ---- Alertas ----
        String eventoAlertaB = crearEventoObservacionJson(
                "cam-b-01",
                "Z-B",
                "2026-12-19T14:05:10.000-03:00",
                9001
        );
        MvcResult eventoBResult = mockMvc.perform(post("/api/eventos")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventoAlertaB))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode eventoBJson = objectMapper.readTree(eventoBResult.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(eventoBJson.path("alertas_generadas").asInt()).isGreaterThan(0);
        String alertaIdB = eventoBJson.path("alertas").get(0).path("id").asString();
        assertThat(alertaIdB).isNotBlank();

        assertThat(extractFieldList(getJson("/api/alertas", EMP_02), "id")).contains(alertaIdB);
        assertThat(extractFieldList(getJson("/api/alertas", EMP_01), "id")).doesNotContain(alertaIdB);

        mockMvc.perform(post("/api/alertas/{id}/falso-positivo", alertaIdB)
                        .header(HEADER_EMPRESA, EMP_01)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Intento cruzado desde EMP-01\"}"))
                .andExpect(status().isNotFound());

        // ---- Escenas ----
        String escenaBPayload = crearEscenaJson("cam-b-01", "Z-A", "2026-12-19T14:10:00.000-03:00");
        MvcResult escenaBResult = mockMvc.perform(post("/api/escenas")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(escenaBPayload))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode escenaBJson = objectMapper.readTree(escenaBResult.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String escenaIdB = escenaBJson.path("id").asString();
        assertThat(escenaIdB).isNotBlank();

        JsonNode escenasB = getJson("/api/escenas", EMP_02);
        JsonNode escenasA = getJson("/api/escenas", EMP_01);
        assertThat(extractFieldList(escenasB, "id")).contains(escenaIdB);
        assertThat(extractFieldList(escenasA, "id")).doesNotContain(escenaIdB);
        assertThat(escenasA.toString())
                .doesNotContain("2026-12-19T14:10:00.000-03:00")
                .doesNotContain("cam-b-01");

        mockMvc.perform(get("/api/escenas/{id}", escenaIdB).header(HEADER_EMPRESA, EMP_01))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/escenas/{id}", escenaIdB)
                        .header(HEADER_EMPRESA, EMP_01)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\":\"despejada\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/escenas/{id}/impacto", escenaIdB).header(HEADER_EMPRESA, EMP_01))
                .andExpect(status().isNotFound());

        // Ambas empresas pueden tener su propio E-0001 sin cruzarse
        String escenaAPayload = crearEscenaJson("cam-01", "Z-D", "2026-12-19T14:11:00.000-03:00");
        MvcResult escenaAResult = mockMvc.perform(post("/api/escenas")
                        .header(HEADER_EMPRESA, EMP_01)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(escenaAPayload))
                .andExpect(status().isCreated())
                .andReturn();
        String escenaIdA = objectMapper.readTree(
                escenaAResult.getResponse().getContentAsString(StandardCharsets.UTF_8)
        ).path("id").asString();
        mockMvc.perform(get("/api/escenas/{id}", escenaIdA).header(HEADER_EMPRESA, EMP_01))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.zona").value("Z-D"))
                .andExpect(jsonPath("$.camara").value("cam-01"));
        mockMvc.perform(get("/api/escenas/{id}", escenaIdB).header(HEADER_EMPRESA, EMP_02))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.zona").value("Z-A"))
                .andExpect(jsonPath("$.camara").value("cam-b-01"));

        // ---- Observaciones, área, conversación de agentes y auditoría ----
        String tsAreaB = "2026-12-19T14:20:00.000-03:00";
        String areaBPayload = crearEventoAreaJson("cam-b-area", tsAreaB);
        mockMvc.perform(post("/api/eventos")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(areaBPayload))
                .andExpect(status().isCreated());

        MvcResult inspeccionBResult = mockMvc.perform(post("/api/instrucciones/inspeccionar")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "zona": "Z-D",
                                  "motivo": "Inspeccion aislada EMP-02",
                                  "prioridad": "alta"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String instruccionIdB = objectMapper.readTree(
                inspeccionBResult.getResponse().getContentAsString(StandardCharsets.UTF_8)
        ).path("id").asString();
        assertThat(instruccionIdB).isNotBlank();

        String textoAgenteB = "Mensaje exclusivo EMP-02 aislado";
        MvcResult agenteBResult = mockMvc.perform(post("/api/agentes/conversacion")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "de": "area",
                                  "para": "terreno",
                                  "accion": "observa",
                                  "zona": "Z-D",
                                  "texto": "%s",
                                  "refs": { "instruccion_id": "%s" },
                                  "modelo": "qa-multiempresa",
                                  "es_ejemplo": false
                                }
                                """.formatted(textoAgenteB, instruccionIdB)))
                .andExpect(status().isCreated())
                .andReturn();
        String mensajeIdB = objectMapper.readTree(
                agenteBResult.getResponse().getContentAsString(StandardCharsets.UTF_8)
        ).path("id").asString();
        assertThat(mensajeIdB).isNotBlank();

        TenantInfo emp02Info = empresaRegistryService.buscarPorId(EMP_02).orElseThrow();
        TenantContext.runWithTenant(emp02Info, () -> auditoriaHerramientaService.registrar(
                "herramienta_exclusiva_emp02",
                Map.of("marca", "solo-emp-02"),
                "ok",
                "Auditoria creada en EMP-02",
                0.0,
                5L,
                false
        ));

        JsonNode eventosB = getJson("/api/eventos", EMP_02);
        JsonNode eventosA = getJson("/api/eventos", EMP_01);
        assertThat(eventosB.toString()).contains("cam-b-01");
        assertThat(eventosA.toString())
                .doesNotContain("cam-b-01")
                .doesNotContain("cam-b-area")
                .doesNotContain("2026-12-19T14:05:10.000-03:00");

        JsonNode areaB = getJson("/api/eventos/area", EMP_02);
        JsonNode areaA = getJson("/api/eventos/area", EMP_01);
        assertThat(areaB.toString()).contains("cam-b-area");
        assertThat(areaA.toString()).doesNotContain("cam-b-area").doesNotContain(tsAreaB);

        JsonNode conversacionB = getJson("/api/agentes/conversacion", EMP_02);
        JsonNode conversacionA = getJson("/api/agentes/conversacion", EMP_01);
        assertThat(conversacionB.toString()).contains(textoAgenteB).contains(mensajeIdB);
        assertThat(conversacionA.toString())
                .doesNotContain(textoAgenteB)
                .doesNotContain(mensajeIdB)
                .doesNotContain("Inspeccion aislada EMP-02");

        JsonNode auditoriaB = getJson("/api/agentes/auditoria", EMP_02);
        JsonNode auditoriaA = getJson("/api/agentes/auditoria", EMP_01);
        assertThat(auditoriaB.toString()).contains("herramienta_exclusiva_emp02");
        assertThat(auditoriaA.toString())
                .doesNotContain("herramienta_exclusiva_emp02")
                .doesNotContain("solo-emp-02");

        // ---- Planes ----
        byte[] excelBytes = Files.readAllBytes(DOCS_DIR.resolve("obra_ejemplo.xlsx"));
        long planIdB1 = subirPlan(EMP_02, excelBytes, "usuario_empresa_b");
        long planIdB2 = subirPlan(EMP_02, excelBytes, "usuario_empresa_b_v2");
        assertThat(planIdB2).isGreaterThan(planIdB1);

        JsonNode historialB = getJson("/api/plan/historial", EMP_02);
        JsonNode historialA = getJson("/api/plan/historial", EMP_01);
        assertThat(extractFieldList(historialB, "cargado_por"))
                .contains("usuario_empresa_b", "usuario_empresa_b_v2");
        assertThat(extractFieldList(historialA, "cargado_por"))
                .doesNotContain("usuario_empresa_b", "usuario_empresa_b_v2");
        assertThat(historialA.toString())
                .doesNotContain("usuario_empresa_b")
                .doesNotContain("usuario_empresa_b_v2");

        // planIdB2 es al menos 2 en EMP-02; en EMP-01 no debe existir
        mockMvc.perform(get("/api/plan/historial/{id}", planIdB2).header(HEADER_EMPRESA, EMP_01))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/plan/historial/{id}", planIdB1).header(HEADER_EMPRESA, EMP_02))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cargado_por").value("usuario_empresa_b"));

        // ---- Empresas y cámaras ----
        JsonNode empresas = getJson("/api/empresas", EMP_01);
        List<String> empresaIds = extractFieldList(empresas, "id");
        assertThat(empresaIds).contains(EMP_01, EMP_02);
        for (JsonNode item : empresas) {
            assertThat(item.has("esquema")).isFalse();
            assertThat(item.propertyNames()).containsExactlyInAnyOrder("id", "nombre");
        }

        mockMvc.perform(get("/api/empresas/EMP-02/camaras").header(HEADER_EMPRESA, EMP_01))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/empresas/EMP-02/camaras").header(HEADER_EMPRESA, EMP_02))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].camara", hasItem("cam-b-01")))
                .andExpect(jsonPath("$[*].camara", hasItem("cam-b-area")));
    }

    @Test
    @Order(2)
    void aislamientoWebSocket_emp01NoRecibeMensajesDeEmp02() throws Exception {
        asegurarTrabajadorEnEmpresa(EMP_02, "W-501", "Trabajador B Quinientos Uno");

        TestWsClient wsA = connectWs("empresa=EMP-01&cliente=web&rol=supervisor");
        TestWsClient wsB = connectWs("empresa=EMP-02&cliente=web&rol=supervisor");

        JsonNode estadoA = esperarEstadoWs(EMP_01, 1, 2500);
        JsonNode estadoB = esperarEstadoWs(EMP_02, 1, 2500);
        assertThat(estadoA.path("empresa").asString()).isEqualTo(EMP_01);
        assertThat(estadoA.path("sesiones_activas").asInt()).isEqualTo(1);
        assertThat(estadoA.path("clientes_web").asInt()).isEqualTo(1);
        assertThat(estadoB.path("empresa").asString()).isEqualTo(EMP_02);
        assertThat(estadoB.path("sesiones_activas").asInt()).isEqualTo(1);
        assertThat(estadoB.path("clientes_web").asInt()).isEqualTo(1);

        wsA.clearQueues();
        wsB.clearQueues();

        // 1. Observación + Alerta en EMP-02 (zona y ts únicos para evitar cooldown)
        String obsJson = crearEventoObservacionJson(
                "cam-b-01",
                "Z-C",
                "2026-12-19T15:05:10.000-03:00",
                9002
        );
        mockMvc.perform(post("/api/eventos")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(obsJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas_generadas").value(org.hamcrest.Matchers.greaterThan(0)));

        // 2. Evento de área en EMP-02
        String areaJson = crearEventoAreaJson("cam-b-area", "2026-12-19T15:10:00.000-03:00");
        mockMvc.perform(post("/api/eventos")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(areaJson))
                .andExpect(status().isCreated());

        // 3. Instrucción de inspección en EMP-02
        mockMvc.perform(post("/api/instrucciones/inspeccionar")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "zona": "Z-A",
                                  "motivo": "Inspeccion WS aislada EMP-02",
                                  "prioridad": "alta"
                                }
                                """))
                .andExpect(status().isCreated());

        // 4. Mensaje de agente en EMP-02
        mockMvc.perform(post("/api/agentes/conversacion")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "de": "area",
                                  "para": "terreno",
                                  "accion": "observa",
                                  "zona": "Z-A",
                                  "texto": "Mensaje agente WS exclusivo EMP-02",
                                  "modelo": "qa-ws",
                                  "es_ejemplo": false
                                }
                                """))
                .andExpect(status().isCreated());

        // 5. Cambio de consentimiento en W-501 en EMP-02
        JsonNode w501Actual = getJson("/api/trabajadores/W-501", EMP_02);
        if (w501Actual.path("consentimiento").asBoolean(false)) {
            mockMvc.perform(post("/api/trabajadores/W-501/consentimiento/revocar")
                            .header(HEADER_EMPRESA, EMP_02)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"motivo\":\"Prueba WS\",\"revocado_por\":\"qa\"}"))
                    .andExpect(status().isOk());
        } else {
            mockMvc.perform(post("/api/trabajadores/W-501/consentimiento")
                            .header(HEADER_EMPRESA, EMP_02)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "firmado_por": "Trabajador B Quinientos Uno",
                                      "alcance": "seguridad_obra",
                                      "aceptado": true,
                                      "version_texto": "v1-test"
                                    }
                                    """))
                    .andExpect(status().isOk());
        }

        Set<String> esperados = Set.of("observacion", "alerta", "area", "instruccion", "agente", "consentimiento");
        Set<String> recibidosB = wsB.awaitAllTypes(esperados, Duration.ofSeconds(5));
        assertThat(recibidosB).containsAll(esperados);

        List<JsonNode> mensajesA = wsA.drainFor(Duration.ofMillis(500));
        assertThat(mensajesA)
                .as("El cliente WS de EMP-01 no debe recibir mensajes emitidos por EMP-02")
                .isEmpty();
    }

    @Test
    @Order(3)
    void camaraOtraEmpresa403YEmpresaDesconocida404() throws Exception {
        // Crear instrucción propia en EMP-02 para probar acuse con cámara de EMP-01
        MvcResult instruccionBResult = mockMvc.perform(post("/api/instrucciones/inspeccionar")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "zona": "Z-B",
                                  "motivo": "Inspeccion para prueba de camara cruzada",
                                  "prioridad": "media"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String instruccionIdB = objectMapper.readTree(
                instruccionBResult.getResponse().getContentAsString(StandardCharsets.UTF_8)
        ).path("id").asString();

        // cam-01 (EMP-01) intentando operar en EMP-02 -> 403 CAMARA_OTRA_EMPRESA
        String eventoCamA = crearEventoObservacionJson(
                "cam-01",
                "Z-A",
                "2026-12-19T16:00:00.000-03:00",
                9003
        );
        mockMvc.perform(post("/api/eventos")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventoCamA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("CAMARA_OTRA_EMPRESA"));

        String escenaCamA = crearEscenaJson("cam-01", "Z-A", "2026-12-19T16:05:00.000-03:00");
        mockMvc.perform(post("/api/escenas")
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(escenaCamA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("CAMARA_OTRA_EMPRESA"));

        mockMvc.perform(get("/api/consentimientos/vigentes")
                        .param("camara", "cam-01")
                        .header(HEADER_EMPRESA, EMP_02))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("CAMARA_OTRA_EMPRESA"));

        mockMvc.perform(post("/api/instrucciones/{id}/acuse", instruccionIdB)
                        .header(HEADER_EMPRESA, EMP_02)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\":\"recibida\",\"camara\":\"cam-01\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("CAMARA_OTRA_EMPRESA"));

        assertWsHandshakeRejected("empresa=EMP-02&cliente=vision&camara=cam-01", 403);

        // Empresa desconocida EMP-99 -> 404 EMPRESA_NO_ENCONTRADA
        mockMvc.perform(get("/api/alertas").header(HEADER_EMPRESA, EMP_99))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("EMPRESA_NO_ENCONTRADA"));

        mockMvc.perform(get("/api/trabajadores").header(HEADER_EMPRESA, EMP_99))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("EMPRESA_NO_ENCONTRADA"));

        mockMvc.perform(post("/api/eventos")
                        .header(HEADER_EMPRESA, EMP_99)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventoCamA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("EMPRESA_NO_ENCONTRADA"));

        assertWsHandshakeRejected("empresa=EMP-99", 404);
    }

    @Test
    @Order(4)
    void escalabilidadDiezEmpresas() throws Exception {
        for (int i = 3; i <= 10; i++) {
            String empId = String.format("EMP-%02d", i);
            String esquema = String.format("emp_%02d", i);
            if (empresaRegistryService.buscarPorId(empId).isEmpty()) {
                empresaRegistryService.registrarEmpresaDinamica(empId, "Empresa Dinamica " + i, esquema);
            }
        }

        mockMvc.perform(post("/api/trabajadores")
                        .header(HEADER_EMPRESA, "EMP-10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "id": "W-910",
                                  "alias": "Operario Diez",
                                  "rol": "soldador",
                                  "cuadrilla": "C-10"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("W-910"))
                .andExpect(jsonPath("$.alias").value("Operario Diez"));

        mockMvc.perform(get("/api/trabajadores/W-910").header(HEADER_EMPRESA, "EMP-10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("W-910"))
                .andExpect(jsonPath("$.alias").value("Operario Diez"));

        mockMvc.perform(get("/api/trabajadores/W-910").header(HEADER_EMPRESA, EMP_01))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/trabajadores/W-910").header(HEADER_EMPRESA, EMP_02))
                .andExpect(status().isNotFound());

        JsonNode eppEmp10 = getJson("/api/epp/por-rol", "EMP-10");
        List<String> eppSoldador = StreamSupport.stream(
                        eppEmp10.path("por_rol").path("soldador").spliterator(),
                        false
                )
                .map(JsonNode::asString)
                .toList();
        assertThat(eppSoldador).contains("guantes", "lentes");

        JsonNode empresas = getJson("/api/empresas", EMP_01);
        List<String> ids = extractFieldList(empresas, "id");
        assertThat(ids).contains(
                "EMP-01", "EMP-02", "EMP-03", "EMP-04", "EMP-05",
                "EMP-06", "EMP-07", "EMP-08", "EMP-09", "EMP-10"
        );
    }

    // ---- helpers ----

    private JsonNode getJson(String path, String empresa) throws Exception {
        MvcResult result = mockMvc.perform(get(path).header(HEADER_EMPRESA, empresa))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private long subirPlan(String empresa, byte[] excelBytes, String cargadoPor) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "archivo",
                "obra_ejemplo.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                excelBytes
        );
        MvcResult result = mockMvc.perform(multipart("/api/plan")
                        .file(file)
                        .param("cargado_por", cargadoPor)
                        .header(HEADER_EMPRESA, empresa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode planIdNode = json.path("almacenamiento").path("plan_id");
        assertThat(planIdNode.isNumber()).as("almacenamiento.plan_id debe ser numérico").isTrue();
        return planIdNode.asLong();
    }

    private void asegurarTrabajadorEnEmpresa(String empresa, String id, String alias) throws Exception {
        int status = mockMvc.perform(get("/api/trabajadores/{id}", id).header(HEADER_EMPRESA, empresa))
                .andReturn()
                .getResponse()
                .getStatus();
        if (status == 404) {
            mockMvc.perform(post("/api/trabajadores")
                            .header(HEADER_EMPRESA, empresa)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "id": "%s",
                                      "alias": "%s",
                                      "rol": "constructor",
                                      "cuadrilla": "C-B1"
                                    }
                                    """.formatted(id, alias)))
                    .andExpect(status().isCreated());
        }
    }

    private String crearEventoObservacionJson(String camara, String zona, String ts, int track) throws IOException {
        ObjectNode root = (ObjectNode) objectMapper.readTree(readEjemplo("observacion.json"));
        root.put("camara", camara);
        root.put("zona", zona);
        root.put("ts", ts);
        ArrayNode personas = objectMapper.createArrayNode();
        ObjectNode persona = objectMapper.createObjectNode();
        persona.put("track", track);
        persona.putNull("trabajador");
        persona.putNull("rol");
        persona.put("consentimiento", false);
        persona.put("casco", false);
        persona.putNull("color_casco");
        persona.put("chaleco", false);
        persona.set("cerca_de", objectMapper.createArrayNode());
        personas.add(persona);
        root.set("personas", personas);
        root.set("peligros", objectMapper.createArrayNode());
        return objectMapper.writeValueAsString(root);
    }

    private String crearEventoAreaJson(String camara, String ts) throws IOException {
        ObjectNode root = (ObjectNode) objectMapper.readTree(readEjemplo("area.json"));
        root.put("camara", camara);
        root.put("ts", ts);
        return objectMapper.writeValueAsString(root);
    }

    private String crearEscenaJson(String camara, String zona, String ts) throws IOException {
        ObjectNode root = (ObjectNode) objectMapper.readTree(readEjemplo("escena.json"));
        root.put("camara", camara);
        root.put("zona", zona);
        root.put("ts", ts);
        return objectMapper.writeValueAsString(root);
    }

    private TestWsClient connectWs(String query) throws Exception {
        TestWsClient client = new TestWsClient(objectMapper);
        URI uri = URI.create("ws://127.0.0.1:" + port + "/ws/obra?" + query);
        WebSocket ws = httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(uri, client)
                .get(5, TimeUnit.SECONDS);
        client.attach(ws);
        openedClients.add(client);
        return client;
    }

    private void assertWsHandshakeRejected(String query, int expectedStatus) {
        TestWsClient client = new TestWsClient(objectMapper);
        URI uri = URI.create("ws://127.0.0.1:" + port + "/ws/obra?" + query);
        assertThatThrownBy(() -> httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(uri, client)
                .get(5, TimeUnit.SECONDS))
                .satisfies(ex -> {
                    Throwable cause = unwrapCause(ex);
                    assertThat(cause)
                            .as("Esperaba WebSocketHandshakeException con status %s para query '%s'", expectedStatus, query)
                            .isInstanceOf(WebSocketHandshakeException.class);
                    int actualStatus = ((WebSocketHandshakeException) cause).getResponse().statusCode();
                    assertThat(actualStatus).isEqualTo(expectedStatus);
                });
    }

    private JsonNode esperarEstadoWs(String empresa, int sesionesEsperadas, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        JsonNode ultimo = null;
        while (System.currentTimeMillis() < deadline) {
            ultimo = getJson("/api/ws/estado", empresa);
            if (ultimo.path("sesiones_activas").asInt(-1) == sesionesEsperadas) {
                return ultimo;
            }
            Thread.sleep(40);
        }
        return ultimo;
    }

    private void esperarSinSesionesWs(String empresa, long timeoutMs) throws Exception {
        esperarEstadoWs(empresa, 0, timeoutMs);
    }

    private List<String> extractFieldList(JsonNode arrayNode, String field) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : arrayNode) {
            JsonNode node = item.path(field);
            if (!node.isMissingNode() && !node.isNull()) {
                values.add(node.asString());
            }
        }
        return values;
    }

    private JsonNode findByField(JsonNode arrayNode, String field, String expected) {
        for (JsonNode item : arrayNode) {
            if (expected.equals(item.path(field).asString())) {
                return item;
            }
        }
        throw new AssertionError("No se encontró elemento con " + field + "=" + expected + " en " + arrayNode);
    }

    private static Throwable unwrapCause(Throwable ex) {
        Throwable current = ex;
        while ((current instanceof ExecutionException || current instanceof CompletionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static Path resolveDocsDir() {
        Path p1 = Path.of("../docs").toAbsolutePath().normalize();
        if (Files.isDirectory(p1)) {
            return p1;
        }
        return Path.of("docs").toAbsolutePath().normalize();
    }

    private static String readEjemplo(String filename) throws IOException {
        return Files.readString(EJEMPLOS_DIR.resolve(filename), StandardCharsets.UTF_8);
    }

    private static final class TestWsClient implements WebSocket.Listener {

        private final ObjectMapper mapper;
        private final BlockingQueue<String> rawQueue = new LinkedBlockingQueue<>();
        private final CopyOnWriteArrayList<JsonNode> receivedHistory = new CopyOnWriteArrayList<>();
        private final StringBuilder fragmentBuffer = new StringBuilder();
        private volatile WebSocket webSocket;

        private TestWsClient(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        void attach(WebSocket webSocket) {
            this.webSocket = webSocket;
        }

        void clearQueues() {
            rawQueue.clear();
            receivedHistory.clear();
        }

        Set<String> awaitAllTypes(Set<String> expectedTypes, Duration timeout) throws Exception {
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (JsonNode existing : receivedHistory) {
                seen.add(existing.path("tipo").asString());
            }
            long deadline = System.nanoTime() + timeout.toNanos();
            while (!seen.containsAll(expectedTypes)) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new AssertionError(
                            "Timeout esperando tipos WS " + expectedTypes + ". Vistos: " + seen
                                    + ". Mensajes: " + receivedHistory
                    );
                }
                String raw = rawQueue.poll(remaining, TimeUnit.NANOSECONDS);
                if (raw == null) {
                    throw new AssertionError(
                            "Timeout esperando tipos WS " + expectedTypes + ". Vistos: " + seen
                                    + ". Mensajes: " + receivedHistory
                    );
                }
                JsonNode parsed = mapper.readTree(raw);
                receivedHistory.add(parsed);
                seen.add(parsed.path("tipo").asString());
            }
            return seen;
        }

        List<JsonNode> drainFor(Duration duration) throws Exception {
            List<JsonNode> drained = new ArrayList<>();
            long deadline = System.nanoTime() + duration.toNanos();
            while (true) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    break;
                }
                String raw = rawQueue.poll(remaining, TimeUnit.NANOSECONDS);
                if (raw == null) {
                    break;
                }
                JsonNode parsed = mapper.readTree(raw);
                receivedHistory.add(parsed);
                drained.add(parsed);
            }
            return drained;
        }

        void closeQuietly() {
            WebSocket ws = this.webSocket;
            if (ws == null) {
                return;
            }
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(2, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                try {
                    ws.abort();
                } catch (Exception ignored2) {
                    // nada
                }
            }
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            fragmentBuffer.append(data);
            if (last) {
                rawQueue.offer(fragmentBuffer.toString());
                fragmentBuffer.setLength(0);
            }
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onPing(WebSocket webSocket, java.nio.ByteBuffer message) {
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            // Ignorado durante cierre controlado de tests
        }
    }
}
