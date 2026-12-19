package cl.gremtech.backend;

import cl.gremtech.backend.evento.ObservacionEntity;
import cl.gremtech.backend.evento.ObservacionRepository;
import cl.gremtech.backend.trabajador.ConsentimientoHistorialEntity;
import cl.gremtech.backend.trabajador.ConsentimientoHistorialRepository;
import cl.gremtech.backend.trabajador.QrCodeService;
import cl.gremtech.backend.trabajador.TrabajadorEntity;
import cl.gremtech.backend.trabajador.TrabajadorProperties;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TrabajadorConsentimientoAvanzadoTest {

    private static final Pattern WORKER_ID_PATTERN = Pattern.compile("^W-(\\d{3,})$");
    private static final ZoneOffset ZONA_CHILE = ZoneOffset.of("-03:00");
    private static final AtomicInteger TRACK_SEQ = new AtomicInteger(7000);

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private QrCodeService qrCodeService;

    @Autowired
    private TrabajadorRepository trabajadorRepository;

    @Autowired
    private ConsentimientoHistorialRepository consentimientoHistorialRepository;

    @Autowired
    private ObservacionRepository observacionRepository;

    @Autowired
    private TrabajadorProperties trabajadorProperties;

    @Autowired
    private CacheManager cacheManager;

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

        long deadline = System.currentTimeMillis() + 2500;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> estadoResp = httpGet("/api/ws/estado");
            if (estadoResp.statusCode() == 200) {
                JsonNode estado = objectMapper.readTree(estadoResp.body());
                if (estado.path("sesiones_activas").asInt(-1) == 0) {
                    break;
                }
            }
            Thread.sleep(40);
        }
    }

    @Test
    void crearTrabajadoresLoteCorrelativoManualYAtomicidad() throws Exception {
        // 1. Lote mixto valido: manuales normalizados + autogeneracion correlativa
        ObjectNode reqValido = objectMapper.createObjectNode();
        ArrayNode items = reqValido.putArray("trabajadores");
        items.add(workerJson("W-700", "QA Lote Manual 700", "constructor", "C-LOTE", null));
        items.add(workerJson("w-701", "QA Lote Lower 701", "soldador", "C-LOTE", null));
        items.add(workerJson("TRAB:W-702", "QA Lote Prefijo 702", "ingeniero", null, List.of("Apoyo Lote 702")));
        items.add(workerJson(null, "QA Lote Auto Null", "prevencionista", null, null));
        items.add(workerJson("   ", "QA Lote Auto Blank", "supervisor", "C-LOTE", null));

        HttpResponse<String> respValido = httpPostJson("/api/trabajadores/lote", reqValido.toString());
        assertThat(respValido.statusCode()).isEqualTo(201);
        JsonNode jsonValido = objectMapper.readTree(respValido.body());
        assertThat(jsonValido.path("total").asInt()).isEqualTo(5);
        JsonNode creados = jsonValido.path("trabajadores");
        assertThat(creados.size()).isEqualTo(5);
        assertThat(creados.get(0).path("id").asString()).isEqualTo("W-700");
        assertThat(creados.get(1).path("id").asString()).isEqualTo("W-701");
        assertThat(creados.get(2).path("id").asString()).isEqualTo("W-702");
        assertThat(creados.get(2).path("alias_alternativos").get(0).asString()).isEqualTo("Apoyo Lote 702");

        String auto1 = creados.get(3).path("id").asString();
        String auto2 = creados.get(4).path("id").asString();
        int numAuto1 = parseWorkerNumber(auto1);
        int numAuto2 = parseWorkerNumber(auto2);
        assertThat(numAuto1).isGreaterThan(702);
        assertThat(numAuto2).isEqualTo(numAuto1 + 1);

        // 2. Atomicidad ante duplicado intra-lote (409 CONFLICTO, ninguno persistido)
        ObjectNode reqDupIntra = objectMapper.createObjectNode();
        ArrayNode itemsDupIntra = reqDupIntra.putArray("trabajadores");
        itemsDupIntra.add(workerJson("W-791", "QA Atomico Intra 791", "constructor", null, null));
        itemsDupIntra.add(workerJson("w-791", "QA Atomico Intra Dup 791", "soldador", null, null));
        HttpResponse<String> respDupIntra = httpPostJson("/api/trabajadores/lote", reqDupIntra.toString());
        assertThat(respDupIntra.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(respDupIntra.body()).path("codigo").asString()).isEqualTo("CONFLICTO");
        assertThat(httpGet("/api/trabajadores/W-791").statusCode()).isEqualTo(404);

        // 3. Atomicidad ante colision en BD (409 CONFLICTO, ninguno persistido)
        ObjectNode reqColisionDb = objectMapper.createObjectNode();
        ArrayNode itemsColDb = reqColisionDb.putArray("trabajadores");
        itemsColDb.add(workerJson("W-792", "QA Atomico DB 792", "constructor", null, null));
        itemsColDb.add(workerJson("W-700", "QA Atomico Choca 700", "constructor", null, null));
        HttpResponse<String> respColDb = httpPostJson("/api/trabajadores/lote", reqColisionDb.toString());
        assertThat(respColDb.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(respColDb.body()).path("codigo").asString()).isEqualTo("CONFLICTO");
        assertThat(httpGet("/api/trabajadores/W-792").statusCode()).isEqualTo(404);

        // 4. Atomicidad ante RUT embebido (400 ERROR_VALIDACION, ninguno persistido)
        ObjectNode reqRut = objectMapper.createObjectNode();
        ArrayNode itemsRut = reqRut.putArray("trabajadores");
        itemsRut.add(workerJson("W-793", "QA Atomico Ok 793", "constructor", null, null));
        itemsRut.add(workerJson("W-794", "Operador 12.345.678-5", "constructor", null, null));
        HttpResponse<String> respRut = httpPostJson("/api/trabajadores/lote", reqRut.toString());
        assertThat(respRut.statusCode()).isEqualTo(400);
        JsonNode errRut = objectMapper.readTree(respRut.body());
        assertThat(errRut.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
        assertThat(errorMessageForField(errRut, "trabajadores[1].alias")).contains("19.628");
        assertThat(httpGet("/api/trabajadores/W-793").statusCode()).isEqualTo(404);
        assertThat(httpGet("/api/trabajadores/W-794").statusCode()).isEqualTo(404);

        // 5. Limite maximo excedido (400 ERROR_VALIDACION)
        int maxLote = trabajadorProperties.getMaxLoteCreacion();
        ObjectNode reqMax = objectMapper.createObjectNode();
        ArrayNode itemsMax = reqMax.putArray("trabajadores");
        for (int i = 0; i <= maxLote; i++) {
            itemsMax.add(workerJson(null, "QA Exceso Lote " + i, "constructor", null, null));
        }
        HttpResponse<String> respMax = httpPostJson("/api/trabajadores/lote", reqMax.toString());
        assertThat(respMax.statusCode()).isEqualTo(400);
        JsonNode errMax = objectMapper.readTree(respMax.body());
        assertThat(errMax.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
        assertThat(hasErrorField(errMax, "trabajadores")).isTrue();
    }

    @Test
    void aliasAlternativosNormalizacionBusquedaRutYWsCambioRol() throws Exception {
        // Normalizacion de espacios multiples y deduplicacion (incluye alias principal y case-insensitive)
        HttpResponse<String> createdResp = httpPostJson(
                "/api/trabajadores",
                workerJson(
                        "W-710",
                        "  QA   Alias   Principal  710 ",
                        "constructor",
                        "  C-ALT   710 ",
                        List.of(
                                "  Apodo   Norte   710 ",
                                "apodo norte 710",
                                "QA Alias Principal 710",
                                "   ",
                                "Cuadrilla   Sur   710"
                        )
                ).toString()
        );
        assertThat(createdResp.statusCode()).isEqualTo(201);
        JsonNode created = objectMapper.readTree(createdResp.body());
        assertThat(created.path("alias").asString()).isEqualTo("QA Alias Principal 710");
        assertThat(created.path("cuadrilla").asString()).isEqualTo("C-ALT 710");
        assertThat(extractStringList(created.path("alias_alternativos")))
                .containsExactly("Apodo Norte 710", "Cuadrilla Sur 710");

        // Busqueda ?q= por alias alternativo
        String qAlt = URLEncoder.encode("Apodo Norte 710", StandardCharsets.UTF_8);
        JsonNode searchRes = objectMapper.readTree(httpGet("/api/trabajadores?q=" + qAlt).body());
        assertThat(extractIds(searchRes)).containsExactly("W-710");

        // Crear segundo trabajador para colision de alias alternativo contra alias de otro
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-711", "QA Base Colision 711", "soldador", null, null).toString()
        ).statusCode()).isEqualTo(201);

        // Colision en POST
        HttpResponse<String> colPost = httpPostJson(
                "/api/trabajadores",
                workerJson("W-712", "QA Nuevo 712", "soldador", null, List.of("qa base colision 711")).toString()
        );
        assertThat(colPost.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(colPost.body()).path("codigo").asString()).isEqualTo("CONFLICTO");

        // Colision en PUT
        ObjectNode putCol = objectMapper.createObjectNode();
        putCol.putArray("alias_alternativos").add("qa base colision 711");
        HttpResponse<String> colPut = httpPutJson("/api/trabajadores/W-710", putCol.toString());
        assertThat(colPut.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(colPut.body()).path("codigo").asString()).isEqualTo("CONFLICTO");

        // Rechazo de RUT embebido (Ley 19.628) en alias, alias_alternativos y firmado_por
        for (String rut : List.of("Operador 12.345.678-5", "12345678-K")) {
            HttpResponse<String> badAlias = httpPostJson(
                    "/api/trabajadores",
                    workerJson("W-713", rut, "constructor", null, null).toString()
            );
            assertThat(badAlias.statusCode()).as("alias=%s", rut).isEqualTo(400);
            JsonNode errAlias = objectMapper.readTree(badAlias.body());
            assertThat(errAlias.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
            assertThat(errorMessageForField(errAlias, "alias")).contains("19.628");

            HttpResponse<String> badAlt = httpPostJson(
                    "/api/trabajadores",
                    workerJson("W-713", "QA Valido 713", "constructor", null, List.of(rut)).toString()
            );
            assertThat(badAlt.statusCode()).as("alias_alternativos=%s", rut).isEqualTo(400);
            JsonNode errAlt = objectMapper.readTree(badAlt.body());
            assertThat(errAlt.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
            assertThat(errorMessageForField(errAlt, "alias_alternativos")).contains("19.628");

            HttpResponse<String> badFirma = otorgarConsentimiento("W-710", rut, "QA", "2026-12-18", null, "v1");
            assertThat(badFirma.statusCode()).as("firmado_por=%s", rut).isEqualTo(400);
            JsonNode errFirma = objectMapper.readTree(badFirma.body());
            assertThat(errFirma.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
            assertThat(errorMessageForField(errFirma, "firmado_por")).contains("19.628");
        }

        // Otorgar consentimiento a W-710 y verificar WS "actualizado" SIN alias al cambiar rol
        assertThat(otorgarConsentimiento("W-710", "Firma QA 710", "Demo QA", "2026-12-18", null, "v1").statusCode())
                .isEqualTo(200);

        TestWsClient ws = connectWs("cliente=vision&camara=cam-ws-710");
        waitForWsSessions(1, 2500);
        ws.clearQueues();

        ObjectNode putRol = objectMapper.createObjectNode();
        putRol.put("rol", "prevencionista");
        ArrayNode newAlts = putRol.putArray("alias_alternativos");
        newAlts.add("  Alias   Editado   710 ");
        newAlts.add("alias editado 710");
        HttpResponse<String> putOk = httpPutJson("/api/trabajadores/W-710", putRol.toString());
        assertThat(putOk.statusCode()).isEqualTo(200);
        JsonNode updated = objectMapper.readTree(putOk.body());
        assertThat(updated.path("rol").asString()).isEqualTo("prevencionista");
        assertThat(extractStringList(updated.path("alias_alternativos"))).containsExactly("Alias Editado 710");

        JsonNode wsMsg = ws.awaitMatching(
                n -> "consentimiento".equals(n.path("tipo").asString())
                        && "actualizado".equals(n.path("accion").asString())
                        && "W-710".equals(n.path("trabajador").asString()),
                Duration.ofSeconds(3)
        );
        assertThat(wsMsg.path("rol").asString()).isEqualTo("prevencionista");
        assertThat(wsMsg.path("consentimiento").asBoolean(false)).isTrue();
        assertThat(wsMsg.path("qr_codigo").asString()).isEqualTo("TRAB:W-710");
        assertThat(wsMsg.has("alias")).isFalse();
    }

    @Test
    void vigenciaValidoHastaYDegradacionFailClosed() throws Exception {
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-720", "QA Vigencia Mala 720", "constructor", "C-VIG", null).toString()
        ).statusCode()).isEqualTo(201);

        // valido_hasta < fecha -> 400 ERROR_VALIDACION campo valido_hasta
        HttpResponse<String> badFechaResp = otorgarConsentimiento(
                "W-720", "Firma QA 720", "Demo QA", "2026-12-19", "2026-12-18", "v1"
        );
        assertThat(badFechaResp.statusCode()).isEqualTo(400);
        JsonNode badFechaErr = objectMapper.readTree(badFechaResp.body());
        assertThat(badFechaErr.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
        assertThat(hasErrorField(badFechaErr, "valido_hasta")).isTrue();

        // Worker con valido_hasta en el pasado (inyectado via repository tras otorgar)
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-721", "QA Expirado 721", "soldador", "C-VIG", null).toString()
        ).statusCode()).isEqualTo(201);
        assertThat(otorgarConsentimiento("W-721", "Firma Exp 721", "Demo", "2026-01-01", "2026-12-31", "v1").statusCode())
                .isEqualTo(200);

        TrabajadorEntity entity = trabajadorRepository.findById("W-721").orElseThrow();
        entity.setValidoHasta(LocalDate.now(ZONA_CHILE).minusDays(1));
        trabajadorRepository.save(entity);

        // GET /api/trabajadores/W-721
        JsonNode ficha = objectMapper.readTree(httpGet("/api/trabajadores/W-721").body());
        assertThat(ficha.path("consentimiento").asBoolean(true)).isFalse();
        assertThat(ficha.path("estado_consentimiento").asString()).isEqualTo("expirado");

        // GET /api/consentimientos/vigentes (sin y con incluir_detalle=true) NO incluye TRAB:W-721
        JsonNode vigSimple = objectMapper.readTree(httpGet("/api/consentimientos/vigentes?camara=cam-exp-1").body());
        assertThat(containsString(vigSimple.path("codigos"), "TRAB:W-721")).isFalse();

        JsonNode vigDet = objectMapper.readTree(
                httpGet("/api/consentimientos/vigentes?incluir_detalle=true&camara=cam-exp-1").body()
        );
        assertThat(containsString(vigDet.path("codigos"), "TRAB:W-721")).isFalse();
        assertThat(extractIds(vigDet.path("trabajadores"))).doesNotContain("W-721");

        // GET /api/qr/consultar?codigo=TRAB:W-721
        JsonNode qrExp = objectMapper.readTree(httpGet("/api/qr/consultar?codigo=TRAB:W-721").body());
        assertThat(qrExp.path("consentimiento_vigente").asBoolean(true)).isFalse();
        assertThat(qrExp.path("estado_consentimiento").asString()).isEqualTo("expirado");
        assertThat(qrExp.path("censurar").asBoolean(false)).isTrue();

        // GET /api/trabajadores/W-721/qr/etiqueta contiene EXPIRADO
        HttpResponse<String> svgResp = httpGet("/api/trabajadores/W-721/qr/etiqueta");
        assertThat(svgResp.statusCode()).isEqualTo(200);
        assertThat(svgResp.body()).contains("EXPIRADO");

        // POST /api/eventos con consentimiento: true fuerza false, emite SIN_CONSENTIMIENTO (media) y no_identificadas == 0
        HttpResponse<String> evResp = httpPostJson("/api/eventos", crearEventoPersona("TRAB:W-721", "soldador", true));
        assertThat(evResp.statusCode()).isEqualTo(201);
        JsonNode evJson = objectMapper.readTree(evResp.body());
        assertThat(findAlertSeverity(evJson, "SIN_CONSENTIMIENTO")).isEqualTo("media");
        assertThat(hasAlertCodigo(evJson, "PERSONA_NO_IDENTIFICADA")).isFalse();
        ObservacionEntity obs = observacionRepository.findById(evJson.path("id").asLong()).orElseThrow();
        assertThat(obs.getNoIdentificadas()).isZero();
        assertThat(obs.getPayloadJson()).contains("\"consentimiento\":false");

        // GET /api/reportes/diario
        JsonNode reporte = objectMapper.readTree(httpGet("/api/reportes/diario").body());
        assertThat(reporte.path("consentimientos_expirados").asLong()).isGreaterThanOrEqualTo(1L);
        long registrados = reporte.path("trabajadores_registrados").asLong();
        long vigentes = reporte.path("consentimientos_vigentes").asLong();
        long revocados = reporte.path("consentimientos_revocados").asLong();
        long pendientes = reporte.path("trabajadores_pendientes").asLong();
        assertThat(vigentes + revocados + pendientes).isEqualTo(registrados);
    }

    @Test
    void postRevocarAliasConservaFechaYDevuelve200() throws Exception {
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-730", "QA Post Revocar 730", "constructor", "C-REV", null).toString()
        ).statusCode()).isEqualTo(201);
        assertThat(otorgarConsentimiento("W-730", "Firma Post Rev", "Demo", "2026-11-15", null, "v1").statusCode())
                .isEqualTo(200);

        ObjectNode revBody = objectMapper.createObjectNode();
        revBody.put("motivo", "Revocacion via POST");
        revBody.put("revocado_por", "supervisor_post");
        HttpResponse<String> revResp = httpPostJson("/api/trabajadores/W-730/consentimiento/revocar", revBody.toString());
        assertThat(revResp.statusCode()).isEqualTo(200);
        JsonNode rev = objectMapper.readTree(revResp.body());
        assertThat(rev.path("consentimiento").asBoolean(true)).isFalse();
        assertThat(rev.path("estado_consentimiento").asString()).isEqualTo("revocado");
        assertThat(rev.path("fecha_consentimiento").asString()).isEqualTo("2026-11-15");
        assertThat(rev.path("revocado_en").isString()).isTrue();
        assertThat(rev.path("motivo_revocacion").asString()).isEqualTo("Revocacion via POST");
    }

    @Test
    void historialGlobalFiltrosYExportCsvFormulaInjection() throws Exception {
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-740", "QA Historial A 740", "constructor", null, null).toString()
        ).statusCode()).isEqualTo(201);
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-741", "QA Historial B 741", "soldador", null, null).toString()
        ).statusCode()).isEqualTo(201);

        String payloadFormula = "=CMD|' /C calc'!A0";
        assertThat(otorgarConsentimiento("W-740", payloadFormula, "Demo CSV", "2026-12-18", null, "v1").statusCode())
                .isEqualTo(200);
        ObjectNode revBody = objectMapper.createObjectNode();
        revBody.put("motivo", payloadFormula);
        revBody.put("revocado_por", "audit_csv");
        assertThat(httpPostJson("/api/trabajadores/W-740/consentimiento/revocar", revBody.toString()).statusCode())
                .isEqualTo(200);
        assertThat(otorgarConsentimiento("W-741", "Firma B 741", "Demo", "2026-12-18", null, "v1").statusCode())
                .isEqualTo(200);

        String hoy = LocalDate.now(ZONA_CHILE).toString();
        String urlFiltrado = "/api/consentimientos/historial?trabajador_id=W-740&accion=REVOCADO&desde="
                + hoy + "&hasta=" + hoy + "&limit=1";
        HttpResponse<String> histResp = httpGet(urlFiltrado);
        assertThat(histResp.statusCode()).isEqualTo(200);
        JsonNode hist = objectMapper.readTree(histResp.body());
        assertThat(hist.isArray()).isTrue();
        assertThat(hist.size()).isEqualTo(1);
        assertThat(hist.get(0).path("trabajador_id").asString()).isEqualTo("W-740");
        assertThat(hist.get(0).path("accion").asString()).isEqualTo("REVOCADO");
        assertThat(hist.get(0).path("motivo").asString()).isEqualTo(payloadFormula);

        // Filtros invalidos -> 400
        HttpResponse<String> badAccion = httpGet("/api/consentimientos/historial?accion=BORRADO");
        assertThat(badAccion.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(badAccion.body()).path("codigo").asString()).isEqualTo("ERROR_VALIDACION");

        HttpResponse<String> badRango = httpGet("/api/consentimientos/historial?desde=2026-12-31&hasta=2026-01-01");
        assertThat(badRango.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(badRango.body()).path("codigo").asString()).isEqualTo("ERROR_VALIDACION");

        // Export CSV con proteccion contra formula injection
        HttpResponse<String> csvResp = httpGet("/api/consentimientos/historial/export?trabajador_id=W-740");
        assertThat(csvResp.statusCode()).isEqualTo(200);
        assertThat(csvResp.headers().firstValue("Content-Type").orElse("")).contains("text/csv");
        assertThat(csvResp.headers().firstValue("Content-Disposition").orElse("")).contains("attachment");
        String csv = csvResp.body();
        String[] lineas = csv.stripTrailing().split("\n");
        assertThat(lineas[0])
                .isEqualTo("id,trabajador_id,accion,firmado_por,alcance,fecha_consentimiento,version_texto,motivo,actor,ts");
        assertThat(lineas.length).isEqualTo(3);
        assertThat(csv).contains("'=" + "CMD|' /C calc'!A0");
        assertThat(csv).doesNotContain(",=CMD|");
    }

    @Test
    void ifNoneMatch304YTelemetriaMultiCamara() throws Exception {
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-750", "QA MultiCam 750", "prevencionista", "C-MC", null).toString()
        ).statusCode()).isEqualTo(201);
        String validoHastaFuturo = LocalDate.now(ZONA_CHILE).plusDays(30).toString();
        assertThat(otorgarConsentimiento(
                "W-750", "Firma MC 750", "Demo MC", LocalDate.now(ZONA_CHILE).toString(), validoHastaFuturo, "v1"
        ).statusCode()).isEqualTo(200);

        // Poll 1: cam-m1 sin detalle -> 200
        HttpResponse<String> poll1 = httpGet("/api/consentimientos/vigentes?camara=cam-m1");
        assertThat(poll1.statusCode()).isEqualTo(200);
        String etag1 = poll1.headers().firstValue("ETag").orElse("");
        assertThat(etag1).isNotBlank();
        assertThat(poll1.headers().firstValue("X-Consentimiento-Version").orElse("")).matches("\\d+");
        assertThat(poll1.headers().firstValue("Cache-Control").orElse("")).contains("no-store");

        // Poll 2: If-None-Match + X-Camara: cam-m1 -> 304 Not Modified
        HttpRequest req304Simple = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/consentimientos/vigentes"))
                .header("If-None-Match", etag1)
                .header("X-Camara", "cam-m1")
                .GET()
                .build();
        HttpResponse<String> poll304Simple = httpClient.send(req304Simple, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(poll304Simple.statusCode()).isEqualTo(304);
        assertThat(poll304Simple.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(poll304Simple.headers().firstValue("ETag").orElse("")).isEqualTo(etag1);

        // Poll 3: cam-m2 con incluir_detalle=true -> 200 y valido_hasta en trabajadores[]
        HttpResponse<String> pollDet = httpGet("/api/consentimientos/vigentes?camara=cam-m2&incluir_detalle=true");
        assertThat(pollDet.statusCode()).isEqualTo(200);
        String etagDet = pollDet.headers().firstValue("ETag").orElse("");
        assertThat(etagDet).isNotBlank();
        JsonNode detJson = objectMapper.readTree(pollDet.body());
        JsonNode w750 = findById(detJson.path("trabajadores"), "W-750");
        assertThat(w750).isNotNull();
        assertThat(w750.path("valido_hasta").asString()).isEqualTo(validoHastaFuturo);

        // Poll 4: cam-m2 incluir_detalle=true con If-None-Match -> 304 Not Modified
        HttpRequest req304Det = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/consentimientos/vigentes?camara=cam-m2&incluir_detalle=true"))
                .header("If-None-Match", etagDet)
                .GET()
                .build();
        HttpResponse<String> poll304Det = httpClient.send(req304Det, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(poll304Det.statusCode()).isEqualTo(304);
        assertThat(poll304Det.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(poll304Det.headers().firstValue("ETag").orElse("")).isEqualTo(etagDet);

        // Consulta QR con cam-m3
        HttpResponse<String> qrResp = httpGet("/api/qr/consultar?codigo=ZONA:Z-B&camara=cam-m3");
        assertThat(qrResp.statusCode()).isEqualTo(200);

        // Verificar estado-vision multi-camara
        JsonNode estado = objectMapper.readTree(httpGet("/api/consentimientos/estado-vision").body());
        assertThat(estado.path("camaras_activas").asInt()).isGreaterThanOrEqualTo(3);
        assertThat(estado.path("total_not_modified").asLong()).isGreaterThanOrEqualTo(2L);
        assertThat(estado.path("total_consultas_qr").asLong()).isGreaterThanOrEqualTo(1L);

        JsonNode camaras = estado.path("camaras");
        assertThat(findCamara(camaras, "cam-m1")).isNotNull();
        assertThat(findCamara(camaras, "cam-m2")).isNotNull();
        JsonNode camM3 = findCamara(camaras, "cam-m3");
        assertThat(camM3).isNotNull();
        assertThat(camM3.path("total_consultas_qr").asLong()).isGreaterThanOrEqualTo(1L);
    }

    @Test
    void qrGenericoYVerificarImagenPng() throws Exception {
        // GET /api/qr/generar?codigo=ZONA:Z-B&size=256
        HttpResponse<byte[]> zonaPng = httpGetBytes("/api/qr/generar?codigo=ZONA:Z-B&size=256");
        assertThat(zonaPng.statusCode()).isEqualTo(200);
        assertThat(zonaPng.headers().firstValue("Content-Type").orElse("")).contains("image/png");
        assertThat(zonaPng.headers().firstValue("X-QR-Content").orElse("")).isEqualTo("ZONA:Z-B");
        assertThat(qrCodeService.decodificarQrPng(zonaPng.body())).isEqualTo("ZONA:Z-B");

        // GET /api/qr/generar?codigo=MAQ:EXCAVADORA
        HttpResponse<byte[]> maqPng = httpGetBytes("/api/qr/generar?codigo=MAQ:EXCAVADORA");
        assertThat(maqPng.statusCode()).isEqualTo(200);
        assertThat(qrCodeService.decodificarQrPng(maqPng.body())).isEqualTo("MAQ:EXCAVADORA");

        // GET /api/qr/generar?codigo=INVALIDO -> 400 ERROR_VALIDACION
        HttpResponse<String> invResp = httpGet("/api/qr/generar?codigo=INVALIDO");
        assertThat(invResp.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(invResp.body()).path("codigo").asString()).isEqualTo("ERROR_VALIDACION");

        // Preparar trabajadores vigente y pendiente para verificar-imagen
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-760", "QA Imagen Vig 760", "prevencionista", null, null).toString()
        ).statusCode()).isEqualTo(201);
        assertThat(otorgarConsentimiento("W-760", "Firma Img 760", "Demo", "2026-12-18", null, "v1").statusCode())
                .isEqualTo(200);
        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-761", "QA Imagen Pend 761", "constructor", null, null).toString()
        ).statusCode()).isEqualTo(201);

        byte[] pngVig = httpGetBytes("/api/trabajadores/W-760/qr?size=256").body();
        byte[] pngPend = httpGetBytes("/api/trabajadores/W-761/qr?size=256").body();

        // Multipart vigente -> censurar: false
        HttpResponse<String> multiVig = httpPostMultipartPng("/api/qr/verificar-imagen", "archivo", "w760.png", pngVig);
        assertThat(multiVig.statusCode()).isEqualTo(200);
        JsonNode jsonMultiVig = objectMapper.readTree(multiVig.body());
        assertThat(jsonMultiVig.path("decodificado").asBoolean(false)).isTrue();
        assertThat(jsonMultiVig.path("qr_decodificado").asString()).isEqualTo("TRAB:W-760");
        assertThat(jsonMultiVig.path("censurar").asBoolean(true)).isFalse();

        // Raw image/png pendiente -> censurar: true
        HttpResponse<String> rawPend = httpPostBytes("/api/qr/verificar-imagen", "image/png", pngPend);
        assertThat(rawPend.statusCode()).isEqualTo(200);
        JsonNode jsonRawPend = objectMapper.readTree(rawPend.body());
        assertThat(jsonRawPend.path("decodificado").asBoolean(false)).isTrue();
        assertThat(jsonRawPend.path("qr_decodificado").asString()).isEqualTo("TRAB:W-761");
        assertThat(jsonRawPend.path("censurar").asBoolean(false)).isTrue();

        // PNG corrupto y vacio -> 400
        HttpResponse<String> corruptoRaw = httpPostBytes(
                "/api/qr/verificar-imagen", "image/png", "no-es-png".getBytes(StandardCharsets.UTF_8)
        );
        assertThat(corruptoRaw.statusCode()).isEqualTo(400);

        HttpResponse<String> vacioMulti = httpPostMultipartPng(
                "/api/qr/verificar-imagen", "archivo", "vacio.png", new byte[0]
        );
        assertThat(vacioMulti.statusCode()).isEqualTo(400);
    }

    @Test
    void cacheCaffeineYActuatorHealthMetrics() throws Exception {
        assertThat(cacheManager).isInstanceOf(CaffeineCacheManager.class);
        assertThat(cacheManager.getCacheNames()).contains("qrPng", "qrGenericoPng");
        for (String cacheName : cacheManager.getCacheNames()) {
            assertThat(cacheName.toLowerCase()).doesNotContain("consent");
        }

        assertThat(httpPostJson(
                "/api/trabajadores",
                workerJson("W-770", "QA Cache 770", "constructor", null, null).toString()
        ).statusCode()).isEqualTo(201);

        Cache qrCache = cacheManager.getCache("qrPng");
        assertThat(qrCache).isInstanceOf(CaffeineCache.class);
        CaffeineCache caffeineQrCache = (CaffeineCache) qrCache;
        CacheStats statsAntes = caffeineQrCache.getNativeCache().stats();

        assertThat(httpGetBytes("/api/trabajadores/W-770/qr?size=280").statusCode()).isEqualTo(200);
        assertThat(httpGetBytes("/api/trabajadores/W-770/qr?size=280").statusCode()).isEqualTo(200);

        CacheStats statsDespues = caffeineQrCache.getNativeCache().stats();
        assertThat(statsDespues.hitCount()).isGreaterThan(statsAntes.hitCount());

        // Actuator health
        HttpResponse<String> healthResp = httpGet("/actuator/health");
        assertThat(healthResp.statusCode()).isEqualTo(200);
        JsonNode health = objectMapper.readTree(healthResp.body());
        assertThat(health.path("status").asString()).isEqualTo("UP");
        JsonNode comp = health.path("components").path("consentimientoVision");
        assertThat(comp.path("status").asString()).isEqualTo("UP");
        assertThat(comp.path("details").has("version_actual")).isTrue();
        assertThat(comp.path("details").has("camaras_activas")).isTrue();

        // Actuator metrics
        HttpResponse<String> metricsResp = httpGet("/actuator/metrics/gremtech.vision.polls");
        assertThat(metricsResp.statusCode()).isEqualTo(200);
    }

    @Test
    void demoDataSeederRegistraHistorialOtorgado() {
        for (String id : List.of("W-001", "W-002", "W-003", "W-004", "W-005")) {
            List<ConsentimientoHistorialEntity> registros =
                    consentimientoHistorialRepository.findByTrabajadorIdOrderByTsDescIdDesc(id);
            assertThat(registros)
                    .as("Historial inicial para %s", id)
                    .anyMatch(h -> "OTORGADO".equals(h.getAccion()) && "demo_seed".equals(h.getActor()));
        }
    }

    private ObjectNode workerJson(
            String id,
            String alias,
            String rol,
            String cuadrilla,
            List<String> aliasAlternativos
    ) {
        ObjectNode node = objectMapper.createObjectNode();
        if (id == null) {
            node.putNull("id");
        } else {
            node.put("id", id);
        }
        node.put("alias", alias);
        node.put("rol", rol);
        if (cuadrilla != null) {
            node.put("cuadrilla", cuadrilla);
        }
        if (aliasAlternativos != null) {
            ArrayNode arr = node.putArray("alias_alternativos");
            for (String alt : aliasAlternativos) {
                arr.add(alt);
            }
        }
        return node;
    }

    private HttpResponse<String> otorgarConsentimiento(
            String id,
            String firmadoPor,
            String alcance,
            String fecha,
            String validoHasta,
            String versionTexto
    ) throws Exception {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("aceptado", true);
        body.put("firmado_por", firmadoPor);
        body.put("alcance", alcance);
        body.put("fecha", fecha);
        if (validoHasta != null) {
            body.put("valido_hasta", validoHasta);
        }
        body.put("version_texto", versionTexto);
        return httpPostJson("/api/trabajadores/" + id + "/consentimiento", body.toString());
    }

    private String crearEventoPersona(String trabajador, String rol, boolean consentimiento) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("tipo", "observacion");
        root.put("ts", "2026-12-19T11:30:00.000-03:00");
        root.put("camara", "cam-qa-exp");
        root.put("fuente", "webcam");
        root.put("zona", "Z-A");
        root.put("fps", 15.0);

        ArrayNode personas = root.putArray("personas");
        ObjectNode p = personas.addObject();
        p.put("track", TRACK_SEQ.getAndIncrement());
        p.put("trabajador", trabajador);
        p.put("rol", rol);
        p.put("consentimiento", consentimiento);
        p.put("casco", true);
        p.put("color_casco", "amarillo");
        p.put("chaleco", true);
        p.putArray("cerca_de");

        root.putArray("peligros");
        return root.toString();
    }

    private int parseWorkerNumber(String id) {
        Matcher m = WORKER_ID_PATTERN.matcher(id);
        assertThat(m.matches()).as("id=%s", id).isTrue();
        return Integer.parseInt(m.group(1));
    }

    private boolean hasErrorField(JsonNode errorResponse, String field) {
        for (JsonNode item : errorResponse.path("errores")) {
            if (field.equals(item.path("campo").asString())) {
                return true;
            }
        }
        return false;
    }

    private String errorMessageForField(JsonNode errorResponse, String field) {
        for (JsonNode item : errorResponse.path("errores")) {
            if (field.equals(item.path("campo").asString())) {
                return item.path("mensaje").asString();
            }
        }
        return "";
    }

    private boolean hasAlertCodigo(JsonNode eventResponse, String codigo) {
        for (JsonNode alerta : eventResponse.path("alertas")) {
            if (codigo.equals(alerta.path("codigo").asString())) {
                return true;
            }
        }
        return false;
    }

    private String findAlertSeverity(JsonNode eventResponse, String codigo) {
        for (JsonNode alerta : eventResponse.path("alertas")) {
            if (codigo.equals(alerta.path("codigo").asString())) {
                return alerta.path("severidad").asString();
            }
        }
        return null;
    }

    private boolean containsString(JsonNode arrayNode, String target) {
        for (JsonNode item : arrayNode) {
            if (target.equals(item.asString())) {
                return true;
            }
        }
        return false;
    }

    private List<String> extractIds(JsonNode arrayNode) {
        List<String> ids = new ArrayList<>();
        for (JsonNode item : arrayNode) {
            ids.add(item.path("id").asString());
        }
        return ids;
    }

    private List<String> extractStringList(JsonNode arrayNode) {
        List<String> values = new ArrayList<>();
        for (JsonNode item : arrayNode) {
            values.add(item.asString());
        }
        return values;
    }

    private JsonNode findById(JsonNode arrayNode, String id) {
        for (JsonNode item : arrayNode) {
            if (id.equals(item.path("id").asString())) {
                return item;
            }
        }
        return null;
    }

    private JsonNode findCamara(JsonNode arrayNode, String camara) {
        for (JsonNode item : arrayNode) {
            if (camara.equals(item.path("camara").asString())) {
                return item;
            }
        }
        return null;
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

    private void waitForWsSessions(int expected, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = httpGet("/api/ws/estado");
            if (resp.statusCode() == 200) {
                JsonNode estado = objectMapper.readTree(resp.body());
                if (estado.path("sesiones_activas").asInt(-1) >= expected) {
                    return;
                }
            }
            Thread.sleep(40);
        }
    }

    private HttpResponse<String> httpGet(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<byte[]> httpGetBytes(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<String> httpPostJson(String path, String jsonBody) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpPutJson(String path, String jsonBody) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpPostBytes(String path, String contentType, byte[] body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpPostMultipartPng(
            String path,
            String fieldName,
            String filename,
            byte[] content
    ) throws Exception {
        String boundary = "----GremtechQAPngBoundary" + System.nanoTime();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + filename + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write("Content-Type: image/png\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        out.write(content);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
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
