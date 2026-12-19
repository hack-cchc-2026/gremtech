package cl.gremtech.backend;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WebSocketRealTimeIntegrationTest {

    private static final ObjectMapper STATIC_MAPPER = new ObjectMapper();
    private static final Path EJEMPLOS_DIR = resolveEjemplosDir();
    private static final String SIMULAR_TEMPLATE_JSON = readEjemplo("simular_respuesta.json");
    private static final String OPTIMIZAR_RESPONSE_JSON = readEjemplo("optimizar_respuesta.json");

    private static final AtomicInteger SIMULAR_CALLS = new AtomicInteger(0);
    private static final AtomicInteger OPTIMIZAR_CALLS = new AtomicInteger(0);
    private static final CopyOnWriteArrayList<String> SIMULAR_BODIES = new CopyOnWriteArrayList<>();
    private static final AtomicReference<String> ULTIMO_SIMULAR_BODY = new AtomicReference<>();
    private static final AtomicReference<String> ULTIMO_OPTIMIZAR_BODY = new AtomicReference<>();
    private static final AtomicInteger TRACK_SEQ = new AtomicInteger(1000);
    private static final AtomicBoolean MOCK_ES_EJEMPLO = new AtomicBoolean(false);
    private static final AtomicReference<Double> MOCK_INDICE_BASE = new AtomicReference<>(2.0);
    private static final AtomicReference<Double> MOCK_INDICE_OBSERVADO = new AtomicReference<>(9.5);

    private static HttpServer mockMotorServer;
    private static String mockMotorBaseUrl;

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final List<TestWsClient> openedClients = new ArrayList<>();

    @DynamicPropertySource
    static void registerMotorProperties(DynamicPropertyRegistry registry) {
        ensureMockMotorStarted();
        registry.add("gremtech.motor.base-url", () -> mockMotorBaseUrl);
    }

    private static synchronized void ensureMockMotorStarted() {
        if (mockMotorServer != null) {
            return;
        }
        try {
            mockMotorServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockMotorServer.setExecutor(Executors.newCachedThreadPool());
            mockMotorServer.createContext("/simular", WebSocketRealTimeIntegrationTest::handleSimular);
            mockMotorServer.createContext("/optimizar", WebSocketRealTimeIntegrationTest::handleOptimizar);
            mockMotorServer.start();
            mockMotorBaseUrl = "http://127.0.0.1:" + mockMotorServer.getAddress().getPort();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo iniciar el mock HTTP del motor", e);
        }
    }

    @AfterAll
    static void stopMockMotor() {
        if (mockMotorServer != null) {
            mockMotorServer.stop(0);
            mockMotorServer = null;
        }
    }

    @BeforeEach
    void setUp() {
        SIMULAR_BODIES.clear();
        ULTIMO_SIMULAR_BODY.set(null);
        ULTIMO_OPTIMIZAR_BODY.set(null);
        MOCK_ES_EJEMPLO.set(false);
        MOCK_INDICE_BASE.set(2.0);
        MOCK_INDICE_OBSERVADO.set(9.5);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (TestWsClient client : openedClients) {
            client.closeQuietly();
        }
        openedClients.clear();

        // Garantizar que no quede un override manual activo ni sesiones abiertas entre tests
        HttpResponse<String> climaResp = httpGet("/api/clima");
        if (climaResp.statusCode() == 200) {
            JsonNode climaJson = objectMapper.readTree(climaResp.body());
            if (climaJson.path("override_manual_activo").asBoolean(false)) {
                httpDelete("/api/clima/manual");
                Thread.sleep(350);
            }
        }

        // Esperar cierre de sesiones en el servidor para que cada test parta limpio
        long deadline = System.currentTimeMillis() + 2500;
        while (System.currentTimeMillis() < deadline) {
            JsonNode estado = getJson("/api/ws/estado");
            if (estado.path("sesiones_activas").asInt(-1) == 0) {
                break;
            }
            Thread.sleep(50);
        }
    }

    @Test
    void estadoYPingPong_dosClientesWebYMovil() throws Exception {
        TestWsClient web = connectWs("cliente=web&rol=supervisor");
        TestWsClient movil = connectWs("cliente=movil&rol=portador");

        JsonNode estado = waitForEstado(2, 1, 1, 2500);
        assertThat(estado.path("sesiones_activas").asInt()).isEqualTo(2);
        assertThat(estado.path("clientes_web").asInt()).isEqualTo(1);
        assertThat(estado.path("clientes_movil").asInt()).isEqualTo(1);

        web.sendText("{\"tipo\":\"ping\"}");
        movil.sendText("{\"tipo\":\"ping\"}");

        JsonNode pongWeb = web.awaitByType("pong", Duration.ofSeconds(3));
        JsonNode pongMovil = movil.awaitByType("pong", Duration.ofSeconds(3));

        assertThat(pongWeb.path("tipo").asString()).isEqualTo("pong");
        assertThat(pongWeb.path("ts").asString()).isNotBlank();
        assertThat(pongMovil.path("tipo").asString()).isEqualTo("pong");
        assertThat(pongMovil.path("ts").asString()).isNotBlank();
    }

    @Test
    void flujoCompletoEvento_observacionAlertaRiesgoYClimaEnMotor() throws Exception {
        // Inicializar estado base de riesgo (Z-B#11 en indice=3.0) antes de conectar y medir deltas
        HttpResponse<String> riesgoBase = httpGet("/api/riesgo?fecha=2026-12-19");
        assertThat(riesgoBase.statusCode()).isEqualTo(200);
        Thread.sleep(100);
        SIMULAR_BODIES.clear();
        ULTIMO_SIMULAR_BODY.set(null);

        TestWsClient web = connectWs("cliente=web&rol=supervisor");
        TestWsClient movil = connectWs("cliente=movil&rol=portador");
        TestWsClient constructor = connectWs("cliente=otro&rol=constructor&solo_destinatario=true");
        waitForEstado(3, 1, 1, 2500);

        ObjectNode evento = (ObjectNode) STATIC_MAPPER.readTree(readEjemplo("observacion.json"));
        ArrayNode personas = (ArrayNode) evento.get("personas");
        for (JsonNode persona : personas) {
            ((ObjectNode) persona).put("track", TRACK_SEQ.getAndIncrement());
        }

        HttpResponse<String> postResp = httpPostJson("/api/eventos", objectMapper.writeValueAsString(evento));
        assertThat(postResp.statusCode()).isEqualTo(201);

        // Web y Movil deben recibir observacion, alerta, riesgo (con delta) y RIESGO_ALTO_PROXIMA_HORA
        JsonNode obsWeb = web.awaitByType("observacion", Duration.ofSeconds(3));
        JsonNode obsMovil = movil.awaitByType("observacion", Duration.ofSeconds(3));
        JsonNode obsConstructor = constructor.awaitByType("observacion", Duration.ofSeconds(3));
        assertThat(obsWeb.path("zona").asString()).isEqualTo("Z-B");
        assertThat(obsMovil.path("zona").asString()).isEqualTo("Z-B");
        assertThat(obsConstructor.path("zona").asString()).isEqualTo("Z-B");

        JsonNode alertaWeb = web.awaitMatching(
                n -> "alerta".equals(n.path("tipo").asString()) && !"RIESGO_ALTO_PROXIMA_HORA".equals(n.path("codigo").asString()),
                Duration.ofSeconds(3)
        );
        JsonNode alertaMovil = movil.awaitMatching(
                n -> "alerta".equals(n.path("tipo").asString()) && !"RIESGO_ALTO_PROXIMA_HORA".equals(n.path("codigo").asString()),
                Duration.ofSeconds(3)
        );
        for (JsonNode alerta : List.of(alertaWeb, alertaMovil)) {
            assertThat(alerta.path("id").asString()).isNotBlank();
            assertThat(alerta.path("codigo").asString()).isNotBlank();
            assertThat(alerta.path("destinatarios").isArray()).isTrue();
            assertThat(alerta.path("destinatarios").size()).isGreaterThan(0);
        }

        JsonNode riesgoWeb = web.awaitByType("riesgo", Duration.ofSeconds(4));
        JsonNode riesgoMovil = movil.awaitByType("riesgo", Duration.ofSeconds(4));
        JsonNode riesgoConstructor = constructor.awaitByType("riesgo", Duration.ofSeconds(4));

        for (JsonNode riesgo : List.of(riesgoWeb, riesgoMovil, riesgoConstructor)) {
            assertThat(riesgo.path("motivo").asString()).isEqualTo("observacion");
            assertThat(riesgo.has("es_ejemplo")).isTrue();
            assertThat(riesgo.path("es_ejemplo").asBoolean(true)).isFalse();
            assertThat(riesgo.path("antes").isArray()).isTrue();
            assertThat(riesgo.path("despues").isArray()).isTrue();
            assertThat(riesgo.path("antes").size()).isGreaterThan(0);
            assertThat(riesgo.path("despues").size()).isGreaterThan(0);

            JsonNode celdaAntes = findCelda(riesgo.path("antes"), "Z-B", 11);
            JsonNode celdaDespues = findCelda(riesgo.path("despues"), "Z-B", 11);
            assertThat(celdaAntes).isNotNull();
            assertThat(celdaDespues).isNotNull();
            assertThat(celdaDespues.path("indice").asDouble()).isGreaterThan(celdaAntes.path("indice").asDouble());
            assertThat(celdaDespues.path("prob").asDouble()).isGreaterThan(celdaAntes.path("prob").asDouble());
            assertThat(celdaAntes.path("indice").asDouble()).isEqualTo(2.0);
            assertThat(celdaDespues.path("indice").asDouble()).isEqualTo(9.5);
        }

        JsonNode alertaRiesgoWeb = web.awaitMatching(
                n -> "alerta".equals(n.path("tipo").asString()) && "RIESGO_ALTO_PROXIMA_HORA".equals(n.path("codigo").asString()),
                Duration.ofSeconds(3)
        );
        JsonNode alertaRiesgoMovil = movil.awaitMatching(
                n -> "alerta".equals(n.path("tipo").asString()) && "RIESGO_ALTO_PROXIMA_HORA".equals(n.path("codigo").asString()),
                Duration.ofSeconds(3)
        );
        assertThat(alertaRiesgoWeb.path("zona").asString()).isEqualTo("Z-B");
        assertThat(alertaRiesgoMovil.path("zona").asString()).isEqualTo("Z-B");

        // El 3er cliente (rol=constructor&solo_destinatario=true) NO debe recibir alertas para supervisor/portador ni RIESGO_ALTO_PROXIMA_HORA
        List<JsonNode> mensajesExtraConstructor = constructor.drainFor(Duration.ofMillis(350));
        assertThat(mensajesExtraConstructor)
                .noneMatch(n -> "alerta".equals(n.path("tipo").asString()));
        assertThat(constructor.allReceived())
                .noneMatch(n -> "alerta".equals(n.path("tipo").asString()));

        // Validar que /simular recibio clima[] con 10 elementos (horas 8..17) y claves requeridas
        String bodySimular = ULTIMO_SIMULAR_BODY.get();
        assertThat(bodySimular).isNotBlank();
        JsonNode simularReq = objectMapper.readTree(bodySimular);
        assertClimaParaMotor(simularReq.path("clima"));
    }

    @Test
    void rafagaDeEventos_seAgrupaEnUnSoloRecalculoRiesgo() throws Exception {
        // Asegurar baseline inicial para que la rafaga ejecute exactamente +1 llamada a /simular
        assertThat(httpGet("/api/riesgo?fecha=2026-12-19").statusCode()).isEqualTo(200);
        Thread.sleep(250);

        TestWsClient web = connectWs("cliente=web&rol=supervisor");
        waitForEstado(1, 1, 0, 2500);
        web.clearQueues();

        int llamadasAntes = SIMULAR_CALLS.get();

        String ev1 = crearEventoSimple("Z-A", "2026-12-19T09:10:00.000-03:00", TRACK_SEQ.getAndIncrement(), List.of());
        String ev2 = crearEventoSimple("Z-C", "2026-12-19T09:20:00.000-03:00", TRACK_SEQ.getAndIncrement(), List.of());
        String ev3 = crearEventoSimple("Z-D", "2026-12-19T15:10:00.000-03:00", TRACK_SEQ.getAndIncrement(), List.of());

        long t0 = System.nanoTime();
        HttpResponse<String> r1 = httpPostJson("/api/eventos", ev1);
        HttpResponse<String> r2 = httpPostJson("/api/eventos", ev2);
        HttpResponse<String> r3 = httpPostJson("/api/eventos", ev3);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

        assertThat(r1.statusCode()).isEqualTo(201);
        assertThat(r2.statusCode()).isEqualTo(201);
        assertThat(r3.statusCode()).isEqualTo(201);
        assertThat(elapsedMs).isLessThan(150L);

        // Esperar debounce (150ms) + margen
        Thread.sleep(550);
        web.drainFor(Duration.ofMillis(100));

        long cantidadRiesgo = web.allReceived().stream()
                .filter(n -> "riesgo".equals(n.path("tipo").asString()))
                .count();
        assertThat(cantidadRiesgo).isEqualTo(1);
        assertThat(SIMULAR_CALLS.get() - llamadasAntes).isEqualTo(1);
    }

    @Test
    void peligrosCompatDocx_seNormalizanAntesDeEnviarAlMotor() throws Exception {
        assertThat(httpGet("/api/riesgo?fecha=2026-12-19").statusCode()).isEqualTo(200);
        Thread.sleep(250);
        SIMULAR_BODIES.clear();
        ULTIMO_SIMULAR_BODY.set(null);

        String evento = crearEventoSimple(
                "Z-C",
                "2026-12-19T10:35:00.000-03:00",
                TRACK_SEQ.getAndIncrement(),
                List.of("PELIGRO:ZANJA", "MAQ:EXCAVADORA")
        );

        HttpResponse<String> resp = httpPostJson("/api/eventos", evento);
        assertThat(resp.statusCode()).isEqualTo(201);

        JsonNode simularReq = awaitSimularRequestCon(
                req -> findObservado(req.path("observado"), "Z-C", 10) != null,
                Duration.ofSeconds(4)
        );

        JsonNode obs = findObservado(simularReq.path("observado"), "Z-C", 10);
        assertThat(obs).isNotNull();
        List<String> peligros = new ArrayList<>();
        for (JsonNode p : obs.path("peligros")) {
            peligros.add(p.asString());
        }
        assertThat(peligros)
                .contains("PELIGRO:CAIDA", "PELIGRO:CARGA")
                .doesNotContain("PELIGRO:ZANJA", "MAQ:EXCAVADORA");
    }

    @Test
    void overrideManualClima_emiteWsRiesgoConMotivoClimaYPropagaAMotor() throws Exception {
        assertThat(httpGet("/api/riesgo?fecha=2026-12-19").statusCode()).isEqualTo(200);
        Thread.sleep(250);
        SIMULAR_BODIES.clear();
        ULTIMO_SIMULAR_BODY.set(null);

        TestWsClient web = connectWs("cliente=web&rol=supervisor");
        waitForEstado(1, 1, 0, 2500);

        try {
            HttpResponse<String> manualResp = httpPostJson(
                    "/api/clima/manual",
                    "{\"temperatura_c\":38.0,\"humedad\":60.0,\"hora\":14}"
            );
            assertThat(manualResp.statusCode()).isEqualTo(200);

            JsonNode wsRiesgo = web.awaitByType("riesgo", Duration.ofSeconds(4));
            assertThat(wsRiesgo.path("motivo").asString()).isEqualTo("clima");

            JsonNode celdaDespues = findCelda(wsRiesgo.path("despues"), "Z-D", 14);
            assertThat(celdaDespues).isNotNull();
            assertThat(celdaDespues.path("indice").asDouble()).isEqualTo(10.5);

            JsonNode simularReq = awaitSimularRequestCon(
                    req -> {
                        JsonNode c = findClimaHora(req.path("clima"), 14);
                        return c != null && Math.abs(c.path("temperatura_c").asDouble() - 38.0) < 1e-6;
                    },
                    Duration.ofSeconds(3)
            );
            JsonNode clima14 = findClimaHora(simularReq.path("clima"), 14);
            assertThat(clima14).isNotNull();
            assertThat(clima14.path("temperatura_c").asDouble()).isEqualTo(38.0);
            assertThat(clima14.path("humedad").asDouble()).isEqualTo(60.0);
        } finally {
            HttpResponse<String> delResp = httpDelete("/api/clima/manual");
            assertThat(delResp.statusCode()).isEqualTo(200);
            Thread.sleep(350);
        }
    }

    @Test
    void aprobacionRecomendacion_enviaInstruccionConVozYOptimizarRecibeClima() throws Exception {
        TestWsClient web = connectWs("cliente=web&rol=supervisor");
        TestWsClient movil = connectWs("cliente=movil&rol=portador");
        waitForEstado(2, 1, 1, 2500);

        int optAntes = OPTIMIZAR_CALLS.get();
        HttpResponse<String> crearResp = httpPostJson("/api/recomendaciones", "{\"origen\":\"boton\"}");
        assertThat(crearResp.statusCode()).isEqualTo(201);
        assertThat(OPTIMIZAR_CALLS.get()).isEqualTo(optAntes + 1);

        String optBody = ULTIMO_OPTIMIZAR_BODY.get();
        assertThat(optBody).isNotBlank();
        JsonNode optReq = objectMapper.readTree(optBody);
        assertClimaParaMotor(optReq.path("clima"));

        JsonNode rec = objectMapper.readTree(crearResp.body());
        String recId = rec.path("id").asString();
        assertThat(recId).startsWith("R-");

        HttpResponse<String> decResp = httpPostJson(
                "/api/recomendaciones/" + recId + "/decision",
                "{\"decision\":\"aprobada\",\"motivo\":\"QA\",\"usuario\":\"jefe_obra\"}"
        );
        assertThat(decResp.statusCode()).isEqualTo(200);

        JsonNode instWeb = web.awaitByType("instruccion", Duration.ofSeconds(3));
        JsonNode instMovil = movil.awaitByType("instruccion", Duration.ofSeconds(3));

        assertThat(instWeb.path("mensaje_voz").asString()).isNotBlank();
        assertThat(instMovil.path("mensaje_voz").asString()).isNotBlank();
        assertThat(instWeb.path("recomendacion_id").asString()).isEqualTo(recId);
        assertThat(instMovil.path("recomendacion_id").asString()).isEqualTo(recId);
    }

    @Test
    void syncBajoDemanda_enviaUltimoRiesgoSoloALaSesionSolicitante() throws Exception {
        TestWsClient existente = connectWs("cliente=web&rol=supervisor");
        waitForEstado(1, 1, 0, 2500);

        // Asegurar que exista un ultimo ws_riesgo (tanto en suite completa como corriendo aislado)
        assertThat(httpGet("/api/riesgo?fecha=2026-12-19").statusCode()).isEqualTo(200);
        Thread.sleep(100);
        HttpResponse<String> evResp = httpPostJson(
                "/api/eventos",
                crearEventoSimple("Z-A", "2026-12-19T16:15:00.000-03:00", TRACK_SEQ.getAndIncrement(), List.of())
        );
        assertThat(evResp.statusCode()).isEqualTo(201);
        existente.awaitByType("riesgo", Duration.ofSeconds(4));
        existente.drainFor(Duration.ofMillis(200));
        existente.clearQueues();

        // Conectar un cliente nuevo despues de emitido ws_riesgo y pedir sync
        TestWsClient nuevo = connectWs("cliente=movil&rol=portador");
        waitForEstado(2, 1, 1, 2500);

        nuevo.sendText("{\"tipo\":\"sync\"}");
        JsonNode syncRiesgo = nuevo.awaitByType("riesgo", Duration.ofSeconds(3));
        assertThat(syncRiesgo.path("tipo").asString()).isEqualTo("riesgo");
        assertThat(syncRiesgo.path("despues").isArray()).isTrue();
        assertThat(syncRiesgo.path("despues").size()).isGreaterThan(0);

        // La sesion existente NO debe recibir otro mensaje riesgo por el sync de la sesion nueva
        List<JsonNode> extrasExistente = existente.drainFor(Duration.ofMillis(350));
        assertThat(extrasExistente)
                .noneMatch(n -> "riesgo".equals(n.path("tipo").asString()));
    }

    @Test
    void clientesEstaticosWebYMovil_responden200Html() throws Exception {
        for (String path : List.of("/ws-web.html", "/ws-movil.html")) {
            HttpResponse<String> resp = httpGet(path);
            assertThat(resp.statusCode()).isEqualTo(200);
            String contentType = resp.headers().firstValue("Content-Type").orElse("");
            assertThat(contentType).containsIgnoringCase("text/html");
            assertThat(resp.body()).contains("/ws/obra");
        }
    }

    @Test
    void respuestaEjemplo_incluyeEsEjemploTrueYNoEmiteAlertaRiesgoAlto() throws Exception {
        MOCK_ES_EJEMPLO.set(true);
        MOCK_INDICE_BASE.set(2.0);
        MOCK_INDICE_OBSERVADO.set(9.5);

        assertThat(httpGet("/api/riesgo?fecha=2026-12-19").statusCode()).isEqualTo(200);
        Thread.sleep(200);

        TestWsClient web = connectWs("cliente=web&rol=supervisor");
        waitForEstado(1, 1, 0, 2500);
        web.clearQueues();

        String ev = crearEventoSimple("Z-B", "2026-12-19T12:15:00.000-03:00", TRACK_SEQ.getAndIncrement(), List.of());
        assertThat(httpPostJson("/api/eventos", ev).statusCode()).isEqualTo(201);

        JsonNode riesgo = web.awaitByType("riesgo", Duration.ofSeconds(4));
        assertThat(riesgo.has("es_ejemplo")).isTrue();
        assertThat(riesgo.path("es_ejemplo").asBoolean(false)).isTrue();

        List<JsonNode> extra = web.drainFor(Duration.ofMillis(350));
        assertThat(extra)
                .noneMatch(n -> "alerta".equals(n.path("tipo").asString())
                        && "RIESGO_ALTO_PROXIMA_HORA".equals(n.path("codigo").asString()));
        assertThat(web.allReceived())
                .noneMatch(n -> "alerta".equals(n.path("tipo").asString())
                        && "RIESGO_ALTO_PROXIMA_HORA".equals(n.path("codigo").asString()));
    }

    @Test
    void umbralTres_emiteAlertaRiesgoAltoConIndiceModerado() throws Exception {
        MOCK_ES_EJEMPLO.set(false);
        MOCK_INDICE_BASE.set(2.0);
        MOCK_INDICE_OBSERVADO.set(3.5);

        assertThat(httpGet("/api/riesgo?fecha=2026-12-19").statusCode()).isEqualTo(200);
        Thread.sleep(200);

        TestWsClient web = connectWs("cliente=web&rol=supervisor");
        waitForEstado(1, 1, 0, 2500);
        web.clearQueues();

        String ev = crearEventoSimple("Z-A", "2026-12-19T12:20:00.000-03:00", TRACK_SEQ.getAndIncrement(), List.of());
        assertThat(httpPostJson("/api/eventos", ev).statusCode()).isEqualTo(201);

        JsonNode riesgo = web.awaitByType("riesgo", Duration.ofSeconds(4));
        assertThat(riesgo.path("es_ejemplo").asBoolean(true)).isFalse();
        JsonNode alerta = web.awaitMatching(
                n -> "alerta".equals(n.path("tipo").asString())
                        && "RIESGO_ALTO_PROXIMA_HORA".equals(n.path("codigo").asString())
                        && "Z-A".equals(n.path("zona").asString()),
                Duration.ofSeconds(3)
        );
        assertThat(alerta.path("mensaje").asString()).contains("3.5");
    }

    private TestWsClient connectWs(String query) throws Exception {
        URI uri = URI.create("ws://localhost:" + port + "/ws/obra?" + query);
        TestWsClient client = new TestWsClient(objectMapper);
        WebSocket ws = httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(uri, client)
                .get(5, TimeUnit.SECONDS);
        client.attach(ws);
        openedClients.add(client);
        return client;
    }

    private JsonNode waitForEstado(int sesiones, int web, int movil, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            last = getJson("/api/ws/estado");
            if (last.path("sesiones_activas").asInt(-1) == sesiones
                    && last.path("clientes_web").asInt(-1) == web
                    && last.path("clientes_movil").asInt(-1) == movil) {
                return last;
            }
            Thread.sleep(40);
        }
        return last != null ? last : getJson("/api/ws/estado");
    }

    private JsonNode awaitSimularRequestCon(java.util.function.Predicate<JsonNode> predicate, Duration timeout)
            throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            for (int i = SIMULAR_BODIES.size() - 1; i >= 0; i--) {
                JsonNode parsed = objectMapper.readTree(SIMULAR_BODIES.get(i));
                if (predicate.test(parsed)) {
                    return parsed;
                }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("No se capturo un request /simular que cumpliera el predicado en " + timeout);
    }

    private void assertClimaParaMotor(JsonNode clima) {
        assertThat(clima.isArray()).isTrue();
        assertThat(clima.size()).isEqualTo(10);
        for (int i = 0; i < 10; i++) {
            JsonNode item = clima.get(i);
            assertThat(item.path("hora").asInt()).isEqualTo(8 + i);
            assertThat(item.has("temperatura_c")).isTrue();
            assertThat(item.has("humedad")).isTrue();
            assertThat(item.path("temperatura_c").isNumber()).isTrue();
            assertThat(item.path("humedad").isNumber()).isTrue();
        }
    }

    private String crearEventoSimple(String zona, String ts, int track, List<String> peligrosCodigos) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("tipo", "observacion");
        root.put("ts", ts);
        root.put("camara", "cam-qa");
        root.put("fuente", "webcam");
        root.put("zona", zona);
        root.put("fps", 15.0);

        ArrayNode personas = root.putArray("personas");
        ObjectNode p = personas.addObject();
        p.put("track", track);
        p.put("trabajador", "W-001");
        p.put("rol", "supervisor");
        p.put("consentimiento", true);
        p.put("casco", true);
        p.put("color_casco", "blanco");
        p.put("chaleco", true);
        p.putArray("cerca_de");

        ArrayNode peligros = root.putArray("peligros");
        for (String codigo : peligrosCodigos) {
            ObjectNode pel = peligros.addObject();
            pel.put("codigo", codigo);
            pel.put("fuente", "qr");
        }
        return root.toString();
    }

    private JsonNode findCelda(JsonNode celdas, String zona, int hora) {
        for (JsonNode c : celdas) {
            if (zona.equals(c.path("zona").asString()) && c.path("hora").asInt() == hora) {
                return c;
            }
        }
        return null;
    }

    private JsonNode findObservado(JsonNode observado, String zona, int hora) {
        if (!observado.isArray()) {
            return null;
        }
        for (JsonNode o : observado) {
            if (zona.equals(o.path("zona").asString()) && o.path("hora").asInt() == hora) {
                return o;
            }
        }
        return null;
    }

    private JsonNode findClimaHora(JsonNode clima, int hora) {
        if (!clima.isArray()) {
            return null;
        }
        for (JsonNode c : clima) {
            if (c.path("hora").asInt() == hora) {
                return c;
            }
        }
        return null;
    }

    private JsonNode getJson(String path) throws Exception {
        HttpResponse<String> resp = httpGet(path);
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private HttpResponse<String> httpGet(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpPostJson(String path, String jsonBody) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpDelete(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .DELETE()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void handleSimular(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            writeResponse(exchange, 405, "{\"error\":\"method not allowed\"}");
            return;
        }
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        SIMULAR_CALLS.incrementAndGet();
        SIMULAR_BODIES.add(body);
        ULTIMO_SIMULAR_BODY.set(body);

        JsonNode req = STATIC_MAPPER.readTree(body);
        Set<String> observadas = new HashSet<>();
        JsonNode observadoNode = req.path("observado");
        if (observadoNode.isArray()) {
            for (JsonNode obs : observadoNode) {
                observadas.add(obs.path("zona").asString() + "#" + obs.path("hora").asInt());
            }
        }

        double tempHora14 = Double.NaN;
        JsonNode climaNode = req.path("clima");
        if (climaNode.isArray()) {
            for (JsonNode c : climaNode) {
                if (c.path("hora").asInt() == 14) {
                    tempHora14 = c.path("temperatura_c").asDouble(Double.NaN);
                    break;
                }
            }
        }

        ObjectNode respuesta = (ObjectNode) STATIC_MAPPER.readTree(SIMULAR_TEMPLATE_JSON);
        respuesta.put("es_ejemplo", MOCK_ES_EJEMPLO.get());

        double indiceBase = MOCK_INDICE_BASE.get();
        double indiceObs = MOCK_INDICE_OBSERVADO.get();
        double maxProb = 0.0;
        ArrayNode celdas = (ArrayNode) respuesta.get("celdas");
        for (JsonNode celdaNode : celdas) {
            ObjectNode celda = (ObjectNode) celdaNode;
            String zona = celda.path("zona").asString();
            int hora = celda.path("hora").asInt();
            String key = zona + "#" + hora;

            double prob = 0.0002;
            double indice = indiceBase;
            if (observadas.contains(key)) {
                prob = 0.0012;
                indice = indiceObs;
            }
            if ("Z-D".equals(zona) && hora == 14 && Double.isFinite(tempHora14) && tempHora14 > 35.0) {
                prob = 0.0014;
                indice = 10.5;
            }
            celda.put("prob", prob);
            celda.put("indice", indice);
            if (prob > maxProb) {
                maxProb = prob;
            }
        }

        ObjectNode riesgoJornada = (ObjectNode) respuesta.get("riesgo_jornada");
        riesgoJornada.put("prob", maxProb);
        riesgoJornada.put("incidentes_cada_1000", maxProb * 1000.0);

        writeResponse(exchange, 200, STATIC_MAPPER.writeValueAsString(respuesta));
    }

    private static void handleOptimizar(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            writeResponse(exchange, 405, "{\"error\":\"method not allowed\"}");
            return;
        }
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        OPTIMIZAR_CALLS.incrementAndGet();
        ULTIMO_OPTIMIZAR_BODY.set(body);
        writeResponse(exchange, 200, OPTIMIZAR_RESPONSE_JSON);
    }

    private static void writeResponse(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static Path resolveEjemplosDir() {
        Path p1 = Path.of("../docs/ejemplos").toAbsolutePath().normalize();
        if (Files.isDirectory(p1)) {
            return p1;
        }
        return Path.of("docs/ejemplos").toAbsolutePath().normalize();
    }

    private static String readEjemplo(String filename) {
        try {
            return Files.readString(EJEMPLOS_DIR.resolve(filename), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo leer ejemplo " + filename, e);
        }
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

        void sendText(String payload) {
            webSocket.sendText(payload, true).join();
        }

        void clearQueues() {
            rawQueue.clear();
            receivedHistory.clear();
        }

        List<JsonNode> allReceived() {
            return List.copyOf(receivedHistory);
        }

        JsonNode awaitByType(String tipo, Duration timeout) throws Exception {
            return awaitMatching(n -> tipo.equals(n.path("tipo").asString()), timeout);
        }

        JsonNode awaitMatching(java.util.function.Predicate<JsonNode> predicate, Duration timeout) throws Exception {
            for (JsonNode existing : receivedHistory) {
                if (predicate.test(existing)) {
                    return existing;
                }
            }
            long deadline = System.nanoTime() + timeout.toNanos();
            while (true) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new AssertionError("Timeout esperando mensaje WS. Recibidos: " + receivedHistory);
                }
                String raw = rawQueue.poll(remaining, TimeUnit.NANOSECONDS);
                if (raw == null) {
                    throw new AssertionError("Timeout esperando mensaje WS. Recibidos: " + receivedHistory);
                }
                JsonNode parsed = mapper.readTree(raw);
                receivedHistory.add(parsed);
                if (predicate.test(parsed)) {
                    return parsed;
                }
            }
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
