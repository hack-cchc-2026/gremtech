package cl.gremtech.backend;

import cl.gremtech.backend.alerta.AlertaAtencionService;
import cl.gremtech.backend.alerta.AlertaEntity;
import cl.gremtech.backend.alerta.AlertaRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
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
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AlertaAtencionIntegrationTest {

    private static final String OPTIMIZAR_RESPONSE_JSON = readEjemplo("optimizar_respuesta.json");
    private static final String SIMULAR_RESPONSE_JSON = readEjemplo("simular_respuesta.json");
    private static final AtomicInteger TRACK_SEQ = new AtomicInteger(7000);

    private static HttpServer mockMotor;
    private static String mockMotorUrl;

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AlertaAtencionService alertaAtencionService;

    @Autowired
    private AlertaRepository alertaRepository;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final List<TestWsClient> clients = new ArrayList<>();

    @DynamicPropertySource
    static void registrarMotor(DynamicPropertyRegistry registry) {
        iniciarMockMotor();
        registry.add("gremtech.motor.base-url", () -> mockMotorUrl);
    }

    private static synchronized void iniciarMockMotor() {
        if (mockMotor != null) {
            return;
        }
        try {
            mockMotor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockMotor.setExecutor(Executors.newCachedThreadPool());
            mockMotor.createContext("/simular", ex -> writeJson(ex, SIMULAR_RESPONSE_JSON));
            mockMotor.createContext("/optimizar", ex -> writeJson(ex, OPTIMIZAR_RESPONSE_JSON));
            mockMotor.start();
            mockMotorUrl = "http://127.0.0.1:" + mockMotor.getAddress().getPort();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo iniciar mock del motor", e);
        }
    }

    @AfterAll
    static void detenerMockMotor() {
        if (mockMotor != null) {
            mockMotor.stop(0);
            mockMotor = null;
        }
    }

    @AfterEach
    void cerrarClientes() {
        for (TestWsClient client : clients) {
            client.closeQuietly();
        }
        clients.clear();
    }

    @Test
    void emisionInicial_creaAlertaPendienteConHistorialYValidacionesAntiIgnorado() throws Exception {
        String ts = "2026-12-19T09:15:00.000-03:00";
        String alertaId = emitirAlertaMaterialDesordenado("Z-A", ts);

        mockMvc.perform(get("/api/alertas/" + alertaId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado_atencion", is("pendiente")))
                .andExpect(jsonPath("$.requiere_acuse", is(true)))
                .andExpect(jsonPath("$.nivel_escalamiento", is(0)))
                .andExpect(jsonPath("$.detecciones_recurrentes", is(1)));

        mockMvc.perform(get("/api/alertas/pendientes").param("zona", "Z-A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.requiere_atencion_inmediata", is(true)))
                .andExpect(jsonPath("$.alerta_prioritaria.id").isString())
                .andExpect(jsonPath("$.alertas[*].id", hasItem(alertaId)));

        mockMvc.perform(get("/api/alertas/" + alertaId + "/historial"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].accion", is("EMITIDA")))
                .andExpect(jsonPath("$[0].estado_nuevo", is("pendiente")));

        // Prohibido descartar como falso positivo sin motivo o con motivo muy corto
        mockMvc.perform(post("/api/alertas/" + alertaId + "/falso-positivo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("motivo")));

        mockMvc.perform(post("/api/alertas/" + alertaId + "/falso-positivo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"no\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("motivo")));

        // Prohibido atender sin accion_tomada >= 5 caracteres o sin rol valido
        mockMvc.perform(post("/api/alertas/" + alertaId + "/atender")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"supervisor\",\"accion_tomada\":\"ok\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("accion_tomada")));

        mockMvc.perform(post("/api/alertas/" + alertaId + "/atender")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"externo\",\"accion_tomada\":\"Se ordenaron las tablas\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("rol")));

        // Ley 19.628: bloquear RUT en usuario, nota, accion_tomada y motivo
        mockMvc.perform(post("/api/alertas/" + alertaId + "/acuse")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"supervisor\",\"usuario\":\"Juan 12.345.678-9\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("usuario")));

        mockMvc.perform(post("/api/alertas/" + alertaId + "/acuse")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"supervisor\",\"nota\":\"Revisado por 12.345.678-9\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("nota")));

        mockMvc.perform(post("/api/alertas/" + alertaId + "/atender")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"supervisor\",\"accion_tomada\":\"Retirado por 12345678-9\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("accion_tomada")));

        mockMvc.perform(post("/api/alertas/" + alertaId + "/falso-positivo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Reportado por 12.345.678-K\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("motivo")));
    }

    @Test
    void recordatoriosYEscalamientoProgresivo_lleganAJefeObraYCreanRecomendacion() throws Exception {
        TestWsClient supervisor = connectWs("cliente=web&rol=supervisor&solo_destinatario=true");
        TestWsClient jefeObra = connectWs("cliente=movil&rol=jefe_obra&solo_destinatario=true");
        Thread.sleep(150);

        OffsetDateTime t0 = OffsetDateTime.parse("2026-12-19T10:00:00.000-03:00");
        String alertaId = emitirAlertaMaterialDesordenado("Z-B", t0.toString());

        // +65 s: alerta media (recordatorio 60s, SLA acuse 180s) -> recordatorio #1 sin escalamiento
        var res1 = alertaAtencionService.verificarAlertasDesatendidas(t0.plusSeconds(65));
        assertThat((List<?>) res1.get("alertas_recordadas")).asList().contains(alertaId);

        JsonNode recWs = supervisor.awaitMatching(
                n -> "alerta_recordatorio".equals(n.path("tipo").asString()) && alertaId.equals(n.path("alerta_id").asString()),
                Duration.ofSeconds(3)
        );
        assertThat(recWs.path("mensaje_voz").asString()).contains("Recordatorio 1");
        assertThat(recWs.path("patron_vibracion").isArray()).isTrue();
        assertThat(recWs.path("recordatorios_enviados").asInt()).isEqualTo(1);

        // +190 s: vence 1x SLA acuse media (180s) -> escala a Nivel 1 (media -> alta, bloqueante=true)
        var res2 = alertaAtencionService.verificarAlertasDesatendidas(t0.plusSeconds(190));
        assertThat((List<?>) res2.get("alertas_escaladas")).asList().contains(alertaId);

        JsonNode esc1 = supervisor.awaitMatching(
                n -> "alerta_escalamiento".equals(n.path("tipo").asString())
                        && alertaId.equals(n.path("alerta_id").asString())
                        && n.path("nivel_escalamiento").asInt() == 1,
                Duration.ofSeconds(3)
        );
        assertThat(esc1.path("severidad_efectiva").asString()).isEqualTo("alta");
        assertThat(esc1.path("bloqueante").asBoolean()).isTrue();

        // +400 s: supera 2x SLA acuse media (360s) -> escala a Nivel 2, suma jefe_obra y crea recomendacion
        alertaAtencionService.verificarAlertasDesatendidas(t0.plusSeconds(400));

        JsonNode esc2Jefe = jefeObra.awaitMatching(
                n -> "alerta_escalamiento".equals(n.path("tipo").asString())
                        && alertaId.equals(n.path("alerta_id").asString())
                        && n.path("nivel_escalamiento").asInt() == 2,
                Duration.ofSeconds(3)
        );
        assertThat(esc2Jefe.path("recomendacion_escalamiento_id").asString()).startsWith("R-");
        assertThat(esc2Jefe.path("destinatarios").toString()).contains("jefe_obra");

        // Verificar registro en conversacion entre agentes
        mockMvc.perform(get("/api/agentes/conversacion").param("zona", "Z-B").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].accion", hasItem("escalamiento_alerta")));

        // Nivel 2 exige nota obligatoria (>= 5 chars) para confirmar acuse consciente
        mockMvc.perform(post("/api/alertas/" + alertaId + "/acuse")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"jefe_obra\",\"usuario\":\"jefe_turno\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("nota")));

        mockMvc.perform(post("/api/alertas/" + alertaId + "/acuse")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"jefe_obra\",\"usuario\":\"jefe_turno\",\"nota\":\"Voy en camino a despejar el paso\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado_atencion", is("en_atencion")))
                .andExpect(jsonPath("$.rol_acuse", is("jefe_obra")));
    }

    @Test
    void proteccionAckAndForget_alertaEnAtencionQueVenceResolucionVuelveAEscalar() throws Exception {
        OffsetDateTime t0 = OffsetDateTime.parse("2026-12-19T11:00:00.000-03:00");
        String alertaId = emitirAlertaMaterialDesordenado("Z-C", t0.toString());

        mockMvc.perform(post("/api/alertas/" + alertaId + "/acuse")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"supervisor\",\"usuario\":\"sup_1\",\"ts\":\"" + t0.plusSeconds(20) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado_atencion", is("en_atencion")));

        // Media: SLA resolucion 600s desde acuseTs (t0 + 20s) -> t0 + 650s lo supera
        var res = alertaAtencionService.verificarAlertasDesatendidas(t0.plusSeconds(650));
        assertThat((List<?>) res.get("alertas_escaladas")).asList().contains(alertaId);
        assertThat((List<?>) res.get("alertas_recordadas")).asList().contains(alertaId);

        mockMvc.perform(get("/api/alertas/" + alertaId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado_atencion", is("en_atencion")))
                .andExpect(jsonPath("$.bloqueante", is(true)))
                .andExpect(jsonPath("$.nivel_escalamiento", is(1)));

        mockMvc.perform(post("/api/alertas/" + alertaId + "/atender")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"supervisor\",\"usuario\":\"sup_1\",\"accion_tomada\":\"Material apilado y paso despejado\",\"ts\":\""
                                + t0.plusSeconds(700) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado_atencion", is("atendida")))
                .andExpect(jsonPath("$.bloqueante", is(false)))
                .andExpect(jsonPath("$.tiempo_resolucion_seg", is(700)));
    }

    @Test
    void recurrenciaDuranteCooldownYReincidenciaTrasAtender() throws Exception {
        String ts1 = "2026-12-19T12:00:00.000-03:00";
        String alertaId1 = emitirAlertaMaterialDesordenado("Z-D", ts1);

        // Segunda deteccion dentro de 30s -> 0 alertas nuevas, incrementa detecciones_recurrentes
        MvcResult dup = mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventoDesorden("Z-D", "2026-12-19T12:00:10.000-03:00")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas_generadas", is(0)))
                .andReturn();
        assertThat(objectMapper.readTree(dup.getResponse().getContentAsString()).path("alertas").size()).isZero();

        AlertaEntity entity = alertaRepository.findById(alertaId1).orElseThrow();
        assertThat(entity.getDeteccionesRecurrentesEfectivas()).isEqualTo(2);

        // Atender alerta limpia el cooldown -> deteccion 15s despues dispara alerta nueva de inmediato
        mockMvc.perform(post("/api/alertas/" + alertaId1 + "/atender")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"supervisor\",\"accion_tomada\":\"Se despejaron las tablas del suelo\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado_atencion", is("atendida")));

        MvcResult reinc = mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventoDesorden("Z-D", "2026-12-19T12:00:15.000-03:00")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas[*].codigo", hasItem("MATERIAL_DESORDENADO")))
                .andReturn();

        String alertaId2 = extraerAlertaId(reinc, "MATERIAL_DESORDENADO");
        assertThat(alertaId2).isNotEqualTo(alertaId1);
    }

    @Test
    void syncWebSocketYAcuseDirectoPorWsYEvaluacionPrevencionistaYMetricas() throws Exception {
        String alertaId = emitirAlertaMaterialDesordenado("Z-A", "2026-12-19T14:00:00.000-03:00");

        TestWsClient ws = connectWs("cliente=movil&rol=supervisor&zona=Z-A");
        Thread.sleep(150);

        ws.sendText("{\"tipo\":\"sync\"}");
        JsonNode pendientesWs = ws.awaitByType("alertas_pendientes", Duration.ofSeconds(3));
        assertThat(pendientesWs.path("total").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(pendientesWs.path("alertas").toString()).contains(alertaId);

        // Evaluacion del prevencionista a riesgo alto -> promueve severidad_efectiva y bloqueante
        mockMvc.perform(post("/api/alertas/" + alertaId + "/evaluar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"prevencionista\",\"usuario\":\"prev_1\",\"criterio_riesgo\":\"alto\",\"nota\":\"Paso principal bloqueado\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.criterio_riesgo", is("alto")))
                .andExpect(jsonPath("$.severidad_efectiva", is("alta")))
                .andExpect(jsonPath("$.bloqueante", is(true)));

        // Acuse directo por WebSocket
        ws.sendText("{\"tipo\":\"acuse_alerta\",\"alerta_id\":\"" + alertaId + "\",\"rol\":\"supervisor\",\"usuario\":\"sup_ws\"}");
        JsonNode ackOk = ws.awaitByType("acuse_alerta_ok", Duration.ofSeconds(3));
        assertThat(ackOk.path("alerta_id").asString()).isEqualTo(alertaId);
        assertThat(ackOk.path("estado_atencion").asString()).isEqualTo("en_atencion");

        // Verificar endpoints de metricas, recordatorios y reporte diario
        mockMvc.perform(get("/api/alertas/metricas-atencion"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_alertas").isNumber())
                .andExpect(jsonPath("$.tasa_atencion_pct").isNumber())
                .andExpect(jsonPath("$.por_zona").exists());

        mockMvc.perform(get("/api/recordatorios"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alertas_sin_atender").isArray())
                .andExpect(jsonPath("$.resumen_alertas_pendientes.total").isNumber());

        mockMvc.perform(get("/api/reportes/diario"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alertas_pendientes").isNumber())
                .andExpect(jsonPath("$.alertas_en_atencion").isNumber())
                .andExpect(jsonPath("$.alertas_atendidas").isNumber())
                .andExpect(jsonPath("$.tasa_atencion_alertas_pct").isNumber());
    }

    private String emitirAlertaMaterialDesordenado(String zona, String ts) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventoDesorden(zona, ts)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas[*].codigo", hasItem("MATERIAL_DESORDENADO")))
                .andReturn();
        return extraerAlertaId(result, "MATERIAL_DESORDENADO");
    }

    private String extraerAlertaId(MvcResult result, String codigo) throws Exception {
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        for (JsonNode alerta : root.path("alertas")) {
            if (codigo.equals(alerta.path("codigo").asString())) {
                return alerta.path("id").asString();
            }
        }
        throw new AssertionError("No se encontro alerta " + codigo + " en respuesta: " + root);
    }

    private String eventoDesorden(String zona, String ts) {
        return """
                {
                  "tipo": "observacion",
                  "ts": "%s",
                  "camara": "cam-atencion",
                  "fuente": "webcam",
                  "zona": "%s",
                  "fps": 12.0,
                  "personas": [
                    {
                      "track": %d,
                      "trabajador": "W-001",
                      "rol": "supervisor",
                      "consentimiento": true,
                      "casco": true,
                      "color_casco": "blanco",
                      "chaleco": true,
                      "cerca_de": []
                    }
                  ],
                  "peligros": [
                    {"codigo": "material_desordenado", "fuente": "detector"}
                  ]
                }
                """.formatted(ts, zona, TRACK_SEQ.getAndIncrement());
    }

    private TestWsClient connectWs(String query) throws Exception {
        URI uri = URI.create("ws://localhost:" + port + "/ws/obra?" + query);
        TestWsClient client = new TestWsClient(objectMapper);
        WebSocket ws = httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(uri, client)
                .get(5, TimeUnit.SECONDS);
        client.attach(ws);
        clients.add(client);
        return client;
    }

    private static void writeJson(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String readEjemplo(String filename) {
        Path p1 = Path.of("../docs/ejemplos").resolve(filename).toAbsolutePath().normalize();
        Path target = Files.exists(p1) ? p1 : Path.of("docs/ejemplos").resolve(filename).toAbsolutePath().normalize();
        try {
            return Files.readString(target, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo leer ejemplo " + filename, e);
        }
    }

    private static final class TestWsClient implements WebSocket.Listener {
        private final ObjectMapper mapper;
        private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();
        private final CopyOnWriteArrayList<JsonNode> history = new CopyOnWriteArrayList<>();
        private final StringBuilder buffer = new StringBuilder();
        private volatile WebSocket ws;

        private TestWsClient(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        void attach(WebSocket ws) {
            this.ws = ws;
        }

        void sendText(String payload) {
            ws.sendText(payload, true).join();
        }

        JsonNode awaitByType(String tipo, Duration timeout) throws Exception {
            return awaitMatching(n -> tipo.equals(n.path("tipo").asString()), timeout);
        }

        JsonNode awaitMatching(java.util.function.Predicate<JsonNode> predicate, Duration timeout) throws Exception {
            for (JsonNode item : history) {
                if (predicate.test(item)) {
                    return item;
                }
            }
            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                long remaining = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
                String raw = queue.poll(remaining, TimeUnit.MILLISECONDS);
                if (raw == null) {
                    break;
                }
                JsonNode parsed = mapper.readTree(raw);
                history.add(parsed);
                if (predicate.test(parsed)) {
                    return parsed;
                }
            }
            throw new AssertionError("No se recibio mensaje WS esperado en " + timeout + ". Recibidos: " + history);
        }

        void closeQuietly() {
            if (ws != null) {
                try {
                    ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(2, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    ws.abort();
                }
            }
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                queue.offer(buffer.toString());
                buffer.setLength(0);
            }
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }
    }
}
