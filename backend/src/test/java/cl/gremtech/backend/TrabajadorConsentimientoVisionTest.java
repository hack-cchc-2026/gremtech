package cl.gremtech.backend;

import cl.gremtech.backend.evento.ObservacionEntity;
import cl.gremtech.backend.evento.ObservacionRepository;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.trabajador.ConsentimientoHistorialRepository;
import cl.gremtech.backend.trabajador.QrCodeService;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Collection;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TrabajadorConsentimientoVisionTest {

    private static final Pattern WORKER_ID_PATTERN = Pattern.compile("^W-\\d{3,}$");
    private static final Pattern VISION_QR_PATTERN = Pattern.compile("^TRAB:(W-\\d{3,})$");
    private static final AtomicInteger TRACK_SEQ = new AtomicInteger(5000);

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
    private PlanActivoStore planActivoStore;

    @Autowired
    private ObservacionRepository observacionRepository;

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
    void siguienteIdYAutogeneracionYNormalizacion() throws Exception {
        HttpResponse<String> sigResp = httpGet("/api/trabajadores/siguiente-id");
        assertThat(sigResp.statusCode()).isEqualTo(200);
        JsonNode sigJson = objectMapper.readTree(sigResp.body());
        String previewId = sigJson.path("id").asString();
        assertThat(previewId).matches(WORKER_ID_PATTERN);
        assertThat(sigJson.path("qr_codigo").asString()).isEqualTo("TRAB:" + previewId);
        assertThat(sigJson.path("qr_url").asString()).isEqualTo("/api/trabajadores/" + previewId + "/qr");

        // Auto-generacion con id null
        ObjectNode reqNull = objectMapper.createObjectNode();
        reqNull.putNull("id");
        reqNull.put("alias", "QA Auto Null 501");
        reqNull.put("rol", "constructor");
        reqNull.put("cuadrilla", "C-MOL");
        HttpResponse<String> createdNullResp = httpPostJson("/api/trabajadores", reqNull.toString());
        assertThat(createdNullResp.statusCode()).isEqualTo(201);
        JsonNode createdNull = objectMapper.readTree(createdNullResp.body());
        String autoId1 = createdNull.path("id").asString();
        assertThat(autoId1).matches(WORKER_ID_PATTERN);
        assertThat(createdNull.path("consentimiento").asBoolean(true)).isFalse();
        assertThat(createdNull.path("estado_consentimiento").asString()).isEqualTo("pendiente");
        assertThat(createdNull.path("qr_codigo").asString()).isEqualTo("TRAB:" + autoId1);

        // Auto-generacion con id en blanco
        ObjectNode reqBlank = objectMapper.createObjectNode();
        reqBlank.put("id", "   ");
        reqBlank.put("alias", "QA Auto Blank 502");
        reqBlank.put("rol", "soldador");
        HttpResponse<String> createdBlankResp = httpPostJson("/api/trabajadores", reqBlank.toString());
        assertThat(createdBlankResp.statusCode()).isEqualTo(201);
        JsonNode createdBlank = objectMapper.readTree(createdBlankResp.body());
        String autoId2 = createdBlank.path("id").asString();
        assertThat(autoId2).matches(WORKER_ID_PATTERN).isNotEqualTo(autoId1);
        assertThat(createdBlank.path("consentimiento").asBoolean(true)).isFalse();
        assertThat(createdBlank.path("estado_consentimiento").asString()).isEqualTo("pendiente");
        assertThat(createdBlank.path("qr_codigo").asString()).isEqualTo("TRAB:" + autoId2);

        // Normalizacion minusculas -> mayusculas
        HttpResponse<String> norm1Resp = crearTrabajador("w-510", "QA Norm Minuscula 510", "constructor", "C-MOL");
        assertThat(norm1Resp.statusCode()).isEqualTo(201);
        JsonNode norm1 = objectMapper.readTree(norm1Resp.body());
        assertThat(norm1.path("id").asString()).isEqualTo("W-510");
        assertThat(norm1.path("qr_codigo").asString()).isEqualTo("TRAB:W-510");

        // Normalizacion con prefijo TRAB:
        HttpResponse<String> norm2Resp = crearTrabajador("TRAB:W-511", "QA Norm Prefijo 511", "ingeniero", null);
        assertThat(norm2Resp.statusCode()).isEqualTo(201);
        JsonNode norm2 = objectMapper.readTree(norm2Resp.body());
        assertThat(norm2.path("id").asString()).isEqualTo("W-511");
        assertThat(norm2.path("qr_codigo").asString()).isEqualTo("TRAB:W-511");

        // GET con minusculas y 404 para inexistente
        HttpResponse<String> getNormResp = httpGet("/api/trabajadores/w-510");
        assertThat(getNormResp.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(getNormResp.body()).path("id").asString()).isEqualTo("W-510");

        HttpResponse<String> get404Resp = httpGet("/api/trabajadores/W-99999");
        assertThat(get404Resp.statusCode()).isEqualTo(404);
    }

    @Test
    void validacionesYConflictos409() throws Exception {
        // IDs invalidos
        for (String badId : List.of("ABC", "W-1", "TRAB:")) {
            HttpResponse<String> resp = crearTrabajador(badId, "QA BadId " + Math.abs(badId.hashCode()), "constructor", null);
            assertThat(resp.statusCode()).as("badId=%s", badId).isEqualTo(400);
            JsonNode err = objectMapper.readTree(resp.body());
            assertThat(err.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
            assertThat(hasErrorField(err, "id")).isTrue();
        }

        // RUT chileno como alias (Ley 19.628)
        for (String rut : List.of("12.345.678-5", "12345678-K")) {
            HttpResponse<String> resp = crearTrabajador("W-520", rut, "constructor", null);
            assertThat(resp.statusCode()).as("rut=%s", rut).isEqualTo(400);
            JsonNode err = objectMapper.readTree(resp.body());
            assertThat(err.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
            assertThat(errorMessageForField(err, "alias")).contains("19.628");
        }

        // Rol invalido
        HttpResponse<String> badRolResp = crearTrabajador("W-520", "QA Rol Malo 520", "gerente_invalido", null);
        assertThat(badRolResp.statusCode()).isEqualTo(400);
        JsonNode badRolErr = objectMapper.readTree(badRolResp.body());
        assertThat(badRolErr.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
        assertThat(hasErrorField(badRolErr, "rol")).isTrue();

        // Body faltante
        HttpResponse<String> emptyBodyResp = httpPostJson("/api/trabajadores", "");
        assertThat(emptyBodyResp.statusCode()).isEqualTo(400);
        JsonNode emptyBodyErr = objectMapper.readTree(emptyBodyResp.body());
        assertThat(emptyBodyErr.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
        assertThat(hasErrorField(emptyBodyErr, "body")).isTrue();

        // Crear base y probar conflictos 409
        HttpResponse<String> baseResp = crearTrabajador("W-521", "QA Conflicto Base 521", "soldador", "C-ENF");
        assertThat(baseResp.statusCode()).isEqualTo(201);

        // ID duplicado
        HttpResponse<String> dupIdResp = crearTrabajador("w-521", "QA Otro Alias 522", "soldador", "C-ENF");
        assertThat(dupIdResp.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(dupIdResp.body()).path("codigo").asString()).isEqualTo("CONFLICTO");

        // Alias duplicado con distinto case
        HttpResponse<String> dupAliasResp = crearTrabajador("W-522", "qa conflicto base 521", "soldador", "C-ENF");
        assertThat(dupAliasResp.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(dupAliasResp.body()).path("codigo").asString()).isEqualTo("CONFLICTO");
    }

    @Test
    void listadoFiltrosYActualizacionPut() throws Exception {
        assertThat(crearTrabajador("W-530", "QA Filtro Alfa 530", "soldador", "C-QA530").statusCode()).isEqualTo(201);
        assertThat(crearTrabajador("W-531", "QA Filtro Beta 531", "ingeniero", "C-QA531").statusCode()).isEqualTo(201);
        assertThat(otorgarConsentimiento("W-530", "Firma Alfa", "Alcance QA", "2026-12-18", "v1").statusCode()).isEqualTo(200);

        // Filtro consentimiento=true
        JsonNode consTrue = objectMapper.readTree(httpGet("/api/trabajadores?consentimiento=true").body());
        assertThat(extractIds(consTrue)).contains("W-530").doesNotContain("W-531");

        // Filtro consentimiento=false
        JsonNode consFalse = objectMapper.readTree(httpGet("/api/trabajadores?consentimiento=false").body());
        assertThat(extractIds(consFalse)).contains("W-531").doesNotContain("W-530");

        // Filtro rol
        JsonNode porRol = objectMapper.readTree(httpGet("/api/trabajadores?rol=soldador&cuadrilla=C-QA530").body());
        assertThat(extractIds(porRol)).containsExactly("W-530");

        // Filtro q
        JsonNode porQ = objectMapper.readTree(httpGet("/api/trabajadores?q=Filtro%20Beta%20531").body());
        assertThat(extractIds(porQ)).containsExactly("W-531");

        // PUT actualiza alias, rol, limpia cuadrilla con "" y NO altera consentimiento
        ObjectNode putReq = objectMapper.createObjectNode();
        putReq.put("alias", "QA Filtro Alfa Editado 530");
        putReq.put("rol", "prevencionista");
        putReq.put("cuadrilla", "");
        HttpResponse<String> putResp = httpPutJson("/api/trabajadores/W-530", putReq.toString());
        assertThat(putResp.statusCode()).isEqualTo(200);
        JsonNode updated = objectMapper.readTree(putResp.body());
        assertThat(updated.path("alias").asString()).isEqualTo("QA Filtro Alfa Editado 530");
        assertThat(updated.path("rol").asString()).isEqualTo("prevencionista");
        assertThat(updated.path("cuadrilla").isNull()).isTrue();
        assertThat(updated.path("consentimiento").asBoolean(false)).isTrue();
        assertThat(updated.path("estado_consentimiento").asString()).isEqualTo("vigente");

        // PUT con alias de otro trabajador -> 409 CONFLICT
        ObjectNode putConflict = objectMapper.createObjectNode();
        putConflict.put("alias", "qa filtro beta 531");
        HttpResponse<String> putConflictResp = httpPutJson("/api/trabajadores/W-530", putConflict.toString());
        assertThat(putConflictResp.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(putConflictResp.body()).path("codigo").asString()).isEqualTo("CONFLICTO");
    }

    @Test
    void cicloConsentimientoRevocacionYHistorial() throws Exception {
        assertThat(crearTrabajador("W-540", "QA Ciclo Consent 540", "constructor", "C-MOL").statusCode()).isEqualTo(201);

        // aceptado: false -> 400 ERROR_VALIDACION
        ObjectNode rejectReq = objectMapper.createObjectNode();
        rejectReq.put("aceptado", false);
        rejectReq.put("firmado_por", "QA Worker");
        HttpResponse<String> rejectResp = httpPostJson("/api/trabajadores/W-540/consentimiento", rejectReq.toString());
        assertThat(rejectResp.statusCode()).isEqualTo(400);
        JsonNode rejectErr = objectMapper.readTree(rejectResp.body());
        assertThat(rejectErr.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
        assertThat(hasErrorField(rejectErr, "aceptado")).isTrue();

        // 1. Otorgar
        HttpResponse<String> grant1Resp = otorgarConsentimiento(
                "W-540", "Firma Uno", "Demo QA", "2026-12-18", "v1.0-qa"
        );
        assertThat(grant1Resp.statusCode()).isEqualTo(200);
        JsonNode grant1 = objectMapper.readTree(grant1Resp.body());
        assertThat(grant1.path("consentimiento").asBoolean(false)).isTrue();
        assertThat(grant1.path("estado_consentimiento").asString()).isEqualTo("vigente");
        assertThat(grant1.path("firmado_por").asString()).isEqualTo("Firma Uno");
        assertThat(grant1.path("alcance").asString()).isEqualTo("Demo QA");
        assertThat(grant1.path("fecha_consentimiento").asString()).isEqualTo("2026-12-18");
        assertThat(grant1.path("version_consentimiento").asString()).isEqualTo("v1.0-qa");

        // 2. Revocar con JSON body
        ObjectNode revokeBody = objectMapper.createObjectNode();
        revokeBody.put("motivo", "Retiro temporal");
        revokeBody.put("revocado_por", "prev_qa");
        HttpResponse<String> rev1Resp = httpDeleteJson("/api/trabajadores/W-540/consentimiento", revokeBody.toString());
        assertThat(rev1Resp.statusCode()).isEqualTo(200);
        JsonNode rev1 = objectMapper.readTree(rev1Resp.body());
        assertThat(rev1.path("consentimiento").asBoolean(true)).isFalse();
        assertThat(rev1.path("estado_consentimiento").asString()).isEqualTo("revocado");
        assertThat(rev1.path("revocado_en").isString()).isTrue();
        assertThat(rev1.path("motivo_revocacion").asString()).isEqualTo("Retiro temporal");

        // 3. Re-otorgar limpia revocado_en y motivo_revocacion
        HttpResponse<String> grant2Resp = otorgarConsentimiento(
                "W-540", "Firma Dos", "Demo QA Re", "2026-12-19", "v2.0-qa"
        );
        assertThat(grant2Resp.statusCode()).isEqualTo(200);
        JsonNode grant2 = objectMapper.readTree(grant2Resp.body());
        assertThat(grant2.path("consentimiento").asBoolean(false)).isTrue();
        assertThat(grant2.path("estado_consentimiento").asString()).isEqualTo("vigente");
        assertThat(grant2.path("revocado_en").isNull()).isTrue();
        assertThat(grant2.path("motivo_revocacion").isNull()).isTrue();

        // 4. Revocar por query params
        String q = "?motivo=" + URLEncoder.encode("Fin de turno", StandardCharsets.UTF_8)
                + "&revocado_por=" + URLEncoder.encode("supervisor_qa", StandardCharsets.UTF_8);
        HttpResponse<String> rev2Resp = httpDelete("/api/trabajadores/W-540/consentimiento" + q);
        assertThat(rev2Resp.statusCode()).isEqualTo(200);
        JsonNode rev2 = objectMapper.readTree(rev2Resp.body());
        assertThat(rev2.path("consentimiento").asBoolean(true)).isFalse();
        assertThat(rev2.path("estado_consentimiento").asString()).isEqualTo("revocado");
        assertThat(rev2.path("motivo_revocacion").asString()).isEqualTo("Fin de turno");

        // Historial: 4 entradas descendentes
        HttpResponse<String> histResp = httpGet("/api/trabajadores/W-540/consentimiento/historial");
        assertThat(histResp.statusCode()).isEqualTo(200);
        JsonNode hist = objectMapper.readTree(histResp.body());
        assertThat(hist.isArray()).isTrue();
        assertThat(hist.size()).isEqualTo(4);
        assertThat(hist.get(0).path("accion").asString()).isEqualTo("REVOCADO");
        assertThat(hist.get(0).path("motivo").asString()).isEqualTo("Fin de turno");
        assertThat(hist.get(0).path("actor").asString()).isEqualTo("supervisor_qa");
        assertThat(hist.get(1).path("accion").asString()).isEqualTo("OTORGADO");
        assertThat(hist.get(1).path("firmado_por").asString()).isEqualTo("Firma Dos");
        assertThat(hist.get(2).path("accion").asString()).isEqualTo("REVOCADO");
        assertThat(hist.get(2).path("motivo").asString()).isEqualTo("Retiro temporal");
        assertThat(hist.get(2).path("actor").asString()).isEqualTo("prev_qa");
        assertThat(hist.get(3).path("accion").asString()).isEqualTo("OTORGADO");
        assertThat(hist.get(3).path("firmado_por").asString()).isEqualTo("Firma Uno");

        assertThat(consentimientoHistorialRepository.findByTrabajadorIdOrderByTsDescIdDesc("W-540")).hasSize(4);
    }

    @Test
    void qrPngDecodificableYEtiquetaSvgSegura() throws Exception {
        assertThat(crearTrabajador("W-550", "Equipo <A&B> \"Test\"", "soldador", "C-ENF").statusCode()).isEqualTo(201);

        // QR PNG valido incluso con consentimiento false
        HttpResponse<byte[]> pngResp = httpGetBytes("/api/trabajadores/W-550/qr?size=256");
        assertThat(pngResp.statusCode()).isEqualTo(200);
        assertThat(pngResp.headers().firstValue("Content-Type").orElse("")).contains("image/png");
        assertThat(pngResp.headers().firstValue("X-QR-Content").orElse("")).isEqualTo("TRAB:W-550");

        String decoded = qrCodeService.decodificarQrPng(pngResp.body());
        assertThat(decoded).isEqualTo("TRAB:W-550");
        assertThat(decoded).matches(VISION_QR_PATTERN);

        // Tamanos invalidos -> 400 ERROR_VALIDACION con campo size
        for (int badSize : List.of(50, 2000)) {
            HttpResponse<String> badResp = httpGet("/api/trabajadores/W-550/qr?size=" + badSize);
            assertThat(badResp.statusCode()).as("size=%d", badSize).isEqualTo(400);
            JsonNode err = objectMapper.readTree(badResp.body());
            assertThat(err.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
            assertThat(hasErrorField(err, "size")).isTrue();
        }

        // Etiqueta SVG pendiente y XML escapado
        HttpResponse<String> svgPendResp = httpGet("/api/trabajadores/W-550/qr/etiqueta");
        assertThat(svgPendResp.statusCode()).isEqualTo(200);
        assertThat(svgPendResp.headers().firstValue("Content-Type").orElse("")).contains("image/svg+xml");
        String svgPend = svgPendResp.body();
        assertThat(svgPend).contains("10cm", "12cm", "TRAB:W-550", "PENDIENTE");
        assertThat(svgPend).contains("&lt;A&amp;B&gt;", "&quot;Test&quot;");
        assertThat(svgPend).doesNotContain("<A&B>");

        // Etiqueta SVG vigente
        assertThat(otorgarConsentimiento("W-550", "Equipo QA", "Demo", "2026-12-18", "v1").statusCode()).isEqualTo(200);
        String svgVig = httpGet("/api/trabajadores/W-550/qr/etiqueta").body();
        assertThat(svgVig).contains("VIGENTE", "TRAB:W-550", "&lt;A&amp;B&gt;");

        // Etiqueta SVG revocado
        assertThat(httpDelete("/api/trabajadores/W-550/consentimiento?motivo=QA").statusCode()).isEqualTo(200);
        String svgRev = httpGet("/api/trabajadores/W-550/qr/etiqueta").body();
        assertThat(svgRev).contains("REVOCADO", "TRAB:W-550", "&lt;A&amp;B&gt;");
    }

    @Test
    void consultaQrIndividualYLoteFailClosed() throws Exception {
        assertThat(crearTrabajador("W-560", "QA QR Vigente 560", "prevencionista", null).statusCode()).isEqualTo(201);
        assertThat(crearTrabajador("W-561", "QA QR Pendiente 561", "constructor", "C-MOL").statusCode()).isEqualTo(201);
        assertThat(crearTrabajador("W-562", "QA QR Revocado 562", "soldador", "C-ENF").statusCode()).isEqualTo(201);

        assertThat(otorgarConsentimiento("W-560", "Prev QA", "Demo", "2026-12-18", "v1").statusCode()).isEqualTo(200);
        assertThat(otorgarConsentimiento("W-562", "Sold QA", "Demo", "2026-12-18", "v1").statusCode()).isEqualTo(200);
        assertThat(httpDelete("/api/trabajadores/W-562/consentimiento?motivo=RevocadoQA").statusCode()).isEqualTo(200);

        // Trabajador vigente con prefijo TRAB: y sin prefijo
        for (String codigo : List.of("TRAB:W-560", "W-560")) {
            JsonNode res = objectMapper.readTree(httpGet("/api/qr/consultar?codigo=" + codigo).body());
            assertThat(res.path("valido").asBoolean(false)).isTrue();
            assertThat(res.path("tipo").asString()).isEqualTo("trabajador");
            assertThat(res.path("encontrado").asBoolean(false)).isTrue();
            assertThat(res.path("consentimiento_vigente").asBoolean(false)).isTrue();
            assertThat(res.path("censurar").asBoolean(true)).isFalse();
            assertThat(res.path("trabajador").path("rol").asString()).isEqualTo("prevencionista");
        }

        // Pendiente, revocado y desconocido -> fail-closed (censurar: true)
        JsonNode pend = objectMapper.readTree(httpGet("/api/qr/consultar?codigo=TRAB:W-561").body());
        assertThat(pend.path("encontrado").asBoolean(false)).isTrue();
        assertThat(pend.path("censurar").asBoolean(false)).isTrue();

        JsonNode rev = objectMapper.readTree(httpGet("/api/qr/consultar?codigo=TRAB:W-562").body());
        assertThat(rev.path("encontrado").asBoolean(false)).isTrue();
        assertThat(rev.path("estado_consentimiento").asString()).isEqualTo("revocado");
        assertThat(rev.path("censurar").asBoolean(false)).isTrue();

        JsonNode unkTrab = objectMapper.readTree(httpGet("/api/qr/consultar?codigo=TRAB:W-99998").body());
        assertThat(unkTrab.path("encontrado").asBoolean(true)).isFalse();
        assertThat(unkTrab.path("censurar").asBoolean(false)).isTrue();

        // Zona valida
        JsonNode zona = objectMapper.readTree(httpGet("/api/qr/consultar?codigo=ZONA:Z-B").body());
        assertThat(zona.path("valido").asBoolean(false)).isTrue();
        assertThat(zona.path("tipo").asString()).isEqualTo("zona");
        assertThat(zona.path("encontrado").asBoolean(false)).isTrue();
        assertThat(zona.path("censurar").asBoolean(false)).isTrue();
        assertThat(zona.path("zona").path("nombre").asString()).isNotBlank();
        assertThat(zona.path("zona").path("restricciones_activas").isArray()).isTrue();

        // Peligro valido
        JsonNode peligro = objectMapper.readTree(httpGet("/api/qr/consultar?codigo=PELIGRO:CARGA").body());
        assertThat(peligro.path("valido").asBoolean(false)).isTrue();
        assertThat(peligro.path("tipo").asString()).isEqualTo("peligro");
        assertThat(peligro.path("encontrado").asBoolean(false)).isTrue();
        assertThat(peligro.path("censurar").asBoolean(false)).isTrue();

        // Desconocido, malformado y vacio
        for (String bad : List.of("QR:FOO", "")) {
            String encoded = URLEncoder.encode(bad, StandardCharsets.UTF_8);
            JsonNode inv = objectMapper.readTree(httpGet("/api/qr/consultar?codigo=" + encoded).body());
            assertThat(inv.path("valido").asBoolean(true)).isFalse();
            assertThat(inv.path("tipo").asString()).isEqualTo("desconocido");
            assertThat(inv.path("censurar").asBoolean(false)).isTrue();
        }

        // Lote mixto
        ObjectNode loteReq = objectMapper.createObjectNode();
        ArrayNode codigos = loteReq.putArray("codigos");
        codigos.add("TRAB:W-560");
        codigos.add("TRAB:W-561");
        codigos.add("TRAB:W-562");
        codigos.add("TRAB:W-99998");
        codigos.add("ZONA:Z-B");
        codigos.add("PELIGRO:CARGA");
        codigos.add("QR:FOO");

        HttpResponse<String> loteResp = httpPostJson("/api/qr/consultar-lote", loteReq.toString());
        assertThat(loteResp.statusCode()).isEqualTo(200);
        JsonNode lote = objectMapper.readTree(loteResp.body());
        assertThat(lote.path("total").asInt()).isEqualTo(7);
        assertThat(lote.path("validos").asInt()).isEqualTo(6);
        assertThat(lote.path("trabajadores_autorizados").asInt()).isEqualTo(1);
        assertThat(lote.path("trabajadores_censurados").asInt()).isEqualTo(3);

        JsonNode resultados = lote.path("resultados");
        assertThat(resultados.size()).isEqualTo(7);
        assertThat(resultados.get(0).path("codigo_normalizado").asString()).isEqualTo("TRAB:W-560");
        assertThat(resultados.get(4).path("codigo_normalizado").asString()).isEqualTo("ZONA:Z-B");
        assertThat(resultados.get(5).path("codigo_normalizado").asString()).isEqualTo("PELIGRO:CARGA");
        assertThat(resultados.get(6).path("tipo").asString()).isEqualTo("desconocido");

        // Lote sin body -> 400
        HttpResponse<String> emptyLote = httpPostJson("/api/qr/consultar-lote", "");
        assertThat(emptyLote.statusCode()).isEqualTo(400);
    }

    @Test
    void sincronizacionVisionHeadersEstadoYWebSocket() throws Exception {
        assertThat(crearTrabajador("W-570", "QA Alias Privado 570", "constructor", "C-MOL").statusCode()).isEqualTo(201);

        TestWsClient ws = connectWs("cliente=web&rol=supervisor");
        waitForWsSessions(1, 2500);
        ws.clearQueues();

        // Otorgar -> WS recibe evento consentimiento SIN alias
        assertThat(otorgarConsentimiento("W-570", "Firma WS", "Demo", "2026-12-18", "v1").statusCode()).isEqualTo(200);
        JsonNode wsGrant = ws.awaitMatching(
                n -> "consentimiento".equals(n.path("tipo").asString())
                        && "otorgado".equals(n.path("accion").asString())
                        && "W-570".equals(n.path("trabajador").asString()),
                Duration.ofSeconds(3)
        );
        assertThat(wsGrant.path("qr_codigo").asString()).isEqualTo("TRAB:W-570");
        assertThat(wsGrant.path("codigos_vigentes").isArray()).isTrue();
        assertThat(containsString(wsGrant.path("codigos_vigentes"), "TRAB:W-570")).isTrue();
        assertThat(wsGrant.has("alias")).isFalse();

        // Poll 1: contrato exacto {ts, codigos} + headers anti-cache + ETag + X-Consentimiento-Version
        HttpResponse<String> poll1Resp = httpGet("/api/consentimientos/vigentes?camara=cam-qa-1");
        assertThat(poll1Resp.statusCode()).isEqualTo(200);
        assertThat(poll1Resp.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(poll1Resp.headers().firstValue("Pragma").orElse("")).isEqualTo("no-cache");
        assertThat(poll1Resp.headers().firstValue("ETag").orElse("")).isNotBlank();
        String ver1Str = poll1Resp.headers().firstValue("X-Consentimiento-Version").orElse("");
        assertThat(ver1Str).matches("\\d+");
        long ver1 = Long.parseLong(ver1Str);

        JsonNode poll1 = objectMapper.readTree(poll1Resp.body());
        Collection<String> topKeys = poll1.propertyNames();
        assertThat(topKeys).containsExactlyInAnyOrder("ts", "codigos");
        assertThat(containsString(poll1.path("codigos"), "TRAB:W-570")).isTrue();

        // Poll 2: incluir_detalle=true + header X-Camara: cam-qa-2
        HttpRequest poll2Req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/consentimientos/vigentes?incluir_detalle=true"))
                .header("X-Camara", "cam-qa-2")
                .GET()
                .build();
        HttpResponse<String> poll2Resp = httpClient.send(poll2Req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(poll2Resp.statusCode()).isEqualTo(200);
        JsonNode poll2 = objectMapper.readTree(poll2Resp.body());
        assertThat(poll2.has("version")).isTrue();
        assertThat(poll2.path("codigos").isArray()).isTrue();
        assertThat(poll2.path("trabajadores").isArray()).isTrue();
        assertThat(poll2.path("trabajadores").size()).isGreaterThan(0);

        // estado-vision
        JsonNode estado = objectMapper.readTree(httpGet("/api/consentimientos/estado-vision").body());
        assertThat(estado.path("vision_activa").asBoolean(false)).isTrue();
        assertThat(estado.path("sincronizado").asBoolean(false)).isTrue();
        assertThat(estado.path("ultima_camara_poll").asString()).isEqualTo("cam-qa-2");
        assertThat(estado.path("total_polls").asLong()).isGreaterThanOrEqualTo(2L);

        // Revocar -> WS recibe revocado SIN alias y siguiente poll sube version y omite codigo
        ws.clearQueues();
        assertThat(httpDelete("/api/trabajadores/W-570/consentimiento?motivo=RevWS").statusCode()).isEqualTo(200);
        JsonNode wsRevoke = ws.awaitMatching(
                n -> "consentimiento".equals(n.path("tipo").asString())
                        && "revocado".equals(n.path("accion").asString())
                        && "W-570".equals(n.path("trabajador").asString()),
                Duration.ofSeconds(3)
        );
        assertThat(wsRevoke.has("alias")).isFalse();
        assertThat(containsString(wsRevoke.path("codigos_vigentes"), "TRAB:W-570")).isFalse();

        HttpResponse<String> poll3Resp = httpGet("/api/consentimientos/vigentes?camara=cam-qa-3");
        assertThat(poll3Resp.statusCode()).isEqualTo(200);
        long ver2 = Long.parseLong(poll3Resp.headers().firstValue("X-Consentimiento-Version").orElse("0"));
        assertThat(ver2).isGreaterThan(ver1);
        JsonNode poll3 = objectMapper.readTree(poll3Resp.body());
        assertThat(containsString(poll3.path("codigos"), "TRAB:W-570")).isFalse();
    }

    @Test
    void eventoFailClosedTrasRevocacionYSinRegistro() throws Exception {
        assertThat(crearTrabajador("W-580", "QA FailClosed Rev 580", "constructor", "C-MOL").statusCode()).isEqualTo(201);
        assertThat(otorgarConsentimiento("W-580", "Firma FC", "Demo", "2026-12-18", "v1").statusCode()).isEqualTo(200);
        assertThat(httpDelete("/api/trabajadores/W-580/consentimiento?motivo=RevFC").statusCode()).isEqualTo(200);

        assertThat(crearTrabajador("W-581", "QA FailClosed Vig 581", "prevencionista", null).statusCode()).isEqualTo(201);
        assertThat(otorgarConsentimiento("W-581", "Firma Vig", "Demo", "2026-12-18", "v1").statusCode()).isEqualTo(200);

        assertThat(crearTrabajador("W-582", "QA FailClosed Pend 582", "constructor", "C-MOL").statusCode()).isEqualTo(201);

        // 1. Revocado pero Vision envia consentimiento: true (cache viejo) -> fail-closed, SIN_CONSENTIMIENTO (no cuenta en no_identificadas)
        HttpResponse<String> r1 = httpPostJson("/api/eventos", crearEventoPersona("W-580", "constructor", true));
        assertThat(r1.statusCode()).isEqualTo(201);
        JsonNode j1 = objectMapper.readTree(r1.body());
        assertThat(hasAlertCodigo(j1, "SIN_CONSENTIMIENTO")).isTrue();
        assertThat(hasAlertCodigo(j1, "PERSONA_NO_IDENTIFICADA")).isFalse();
        ObservacionEntity obs1 = observacionRepository.findById(j1.path("id").asLong()).orElseThrow();
        assertThat(obs1.getNoIdentificadas()).isZero();
        assertThat(obs1.getPayloadJson()).contains("\"consentimiento\":false");

        // 2. Registrado sin consentimiento (pendiente) -> SIN_CONSENTIMIENTO, no cuenta en no_identificadas
        HttpResponse<String> rPend = httpPostJson("/api/eventos", crearEventoPersona("W-582", "constructor", false));
        assertThat(rPend.statusCode()).isEqualTo(201);
        JsonNode jPend = objectMapper.readTree(rPend.body());
        assertThat(hasAlertCodigo(jPend, "SIN_CONSENTIMIENTO")).isTrue();
        assertThat(hasAlertCodigo(jPend, "PERSONA_NO_IDENTIFICADA")).isFalse();
        ObservacionEntity obsPend = observacionRepository.findById(jPend.path("id").asLong()).orElseThrow();
        assertThat(obsPend.getNoIdentificadas()).isZero();

        // 3. Trabajador no registrado con TRAB:W-998 y consentimiento: true -> downgrade a false, PERSONA_NO_IDENTIFICADA y no_identificadas=1
        HttpResponse<String> r2 = httpPostJson("/api/eventos", crearEventoPersona("TRAB:W-998", "constructor", true));
        assertThat(r2.statusCode()).isEqualTo(201);
        JsonNode j2 = objectMapper.readTree(r2.body());
        assertThat(hasAlertCodigo(j2, "PERSONA_NO_IDENTIFICADA")).isTrue();
        assertThat(hasAlertCodigo(j2, "SIN_CONSENTIMIENTO")).isFalse();
        ObservacionEntity obs2 = observacionRepository.findById(j2.path("id").asLong()).orElseThrow();
        assertThat(obs2.getNoIdentificadas()).isEqualTo(1);
        assertThat(obs2.getPayloadJson()).contains("\"consentimiento\":false");

        // 4. Persona sin QR (trabajador: null) -> PERSONA_NO_IDENTIFICADA y no_identificadas=1
        HttpResponse<String> rSinQr = httpPostJson("/api/eventos", crearEventoPersona(null, null, false));
        assertThat(rSinQr.statusCode()).isEqualTo(201);
        JsonNode jSinQr = objectMapper.readTree(rSinQr.body());
        assertThat(hasAlertCodigo(jSinQr, "PERSONA_NO_IDENTIFICADA")).isTrue();
        assertThat(hasAlertCodigo(jSinQr, "SIN_CONSENTIMIENTO")).isFalse();
        ObservacionEntity obsSinQr = observacionRepository.findById(jSinQr.path("id").asLong()).orElseThrow();
        assertThat(obsSinQr.getNoIdentificadas()).isEqualTo(1);

        // 5. Trabajador vigente pero Vision envia consentimiento: false (QR vencido >3s o cache viejo) -> SIN_CONSENTIMIENTO, no cuenta en no_identificadas
        HttpResponse<String> r3 = httpPostJson("/api/eventos", crearEventoPersona("W-581", "prevencionista", false));
        assertThat(r3.statusCode()).isEqualTo(201);
        JsonNode j3 = objectMapper.readTree(r3.body());
        assertThat(hasAlertCodigo(j3, "SIN_CONSENTIMIENTO")).isTrue();
        assertThat(hasAlertCodigo(j3, "PERSONA_NO_IDENTIFICADA")).isFalse();
        ObservacionEntity obs3 = observacionRepository.findById(j3.path("id").asLong()).orElseThrow();
        assertThat(obs3.getNoIdentificadas()).isZero();
        assertThat(obs3.getPayloadJson()).contains("\"consentimiento\":false");

        // 6. Trabajador vigente con TRAB:W-581 y consentimiento: true -> normalizado y sin alerta
        HttpResponse<String> r4 = httpPostJson("/api/eventos", crearEventoPersona("TRAB:W-581", "prevencionista", true));
        assertThat(r4.statusCode()).isEqualTo(201);
        JsonNode j4 = objectMapper.readTree(r4.body());
        assertThat(hasAlertCodigo(j4, "PERSONA_NO_IDENTIFICADA")).isFalse();
        assertThat(hasAlertCodigo(j4, "SIN_CONSENTIMIENTO")).isFalse();
        ObservacionEntity obs4 = observacionRepository.findById(j4.path("id").asLong()).orElseThrow();
        assertThat(obs4.getNoIdentificadas()).isZero();
        JsonNode payload4 = objectMapper.readTree(obs4.getPayloadJson());
        JsonNode persona4 = payload4.path("personas").get(0);
        assertThat(persona4.path("trabajador").asString()).isEqualTo("W-581");
        assertThat(persona4.path("consentimiento").asBoolean(false)).isTrue();
    }

    @Test
    void planExcelNoReactivaConsentimientoRevocadoYReporteDiario() throws Exception {
        assertThat(crearTrabajador("W-590", "QA Plan Revocado 590", "constructor", "C-MOL").statusCode()).isEqualTo(201);
        assertThat(otorgarConsentimiento("W-590", "Firma Plan", "Demo", "2026-12-18", "v1").statusCode()).isEqualTo(200);
        assertThat(httpDelete("/api/trabajadores/W-590/consentimiento?motivo=NoReactivar").statusCode()).isEqualTo(200);

        byte[] excelBytes = crearExcelConTrabajador("W-590", "QA Plan Revocado 590", "constructor", "C-MOL", "sí");
        try {
            HttpResponse<String> uploadResp = httpPostMultipart("/api/plan", "archivo", "plan_qa.xlsx", excelBytes);
            assertThat(uploadResp.statusCode()).isEqualTo(200);
            JsonNode uploadJson = objectMapper.readTree(uploadResp.body());
            assertThat(uploadJson.path("ok").asBoolean(false)).isTrue();

            JsonNode trab = objectMapper.readTree(httpGet("/api/trabajadores/W-590").body());
            assertThat(trab.path("consentimiento").asBoolean(true)).isFalse();
            assertThat(trab.path("estado_consentimiento").asString()).isEqualTo("revocado");
        } finally {
            planActivoStore.cargarPlanDesdeDisco();
        }

        // Reporte diario cuadra totales
        JsonNode reporte = objectMapper.readTree(httpGet("/api/reportes/diario").body());
        assertThat(reporte.has("trabajadores_registrados")).isTrue();
        assertThat(reporte.has("consentimientos_vigentes")).isTrue();
        assertThat(reporte.has("consentimientos_revocados")).isTrue();
        assertThat(reporte.has("trabajadores_pendientes")).isTrue();

        long registrados = reporte.path("trabajadores_registrados").asLong();
        long vigentes = reporte.path("consentimientos_vigentes").asLong();
        long revocados = reporte.path("consentimientos_revocados").asLong();
        long pendientes = reporte.path("trabajadores_pendientes").asLong();
        assertThat(vigentes + revocados + pendientes).isEqualTo(registrados);
        assertThat(trabajadorRepository.count()).isEqualTo(registrados);
    }

    private HttpResponse<String> crearTrabajador(String id, String alias, String rol, String cuadrilla) throws Exception {
        ObjectNode body = objectMapper.createObjectNode();
        if (id != null) {
            body.put("id", id);
        } else {
            body.putNull("id");
        }
        body.put("alias", alias);
        body.put("rol", rol);
        if (cuadrilla != null) {
            body.put("cuadrilla", cuadrilla);
        }
        return httpPostJson("/api/trabajadores", body.toString());
    }

    private HttpResponse<String> otorgarConsentimiento(
            String id,
            String firmadoPor,
            String alcance,
            String fecha,
            String versionTexto
    ) throws Exception {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("aceptado", true);
        body.put("firmado_por", firmadoPor);
        body.put("alcance", alcance);
        body.put("fecha", fecha);
        body.put("version_texto", versionTexto);
        return httpPostJson("/api/trabajadores/" + id + "/consentimiento", body.toString());
    }

    private String crearEventoPersona(String trabajador, String rol, boolean consentimiento) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("tipo", "observacion");
        root.put("ts", "2026-12-19T11:15:00.000-03:00");
        root.put("camara", "cam-qa-fc");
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
        p.put("color_casco", "blanco");
        p.put("chaleco", true);
        p.putArray("cerca_de");

        root.putArray("peligros");
        return root.toString();
    }

    private byte[] crearExcelConTrabajador(
            String id,
            String alias,
            String rol,
            String cuadrilla,
            String consentimiento
    ) throws Exception {
        Path excelPath = resolveDocsDir().resolve("obra_ejemplo.xlsx");
        try (InputStream is = Files.newInputStream(excelPath);
             XSSFWorkbook workbook = new XSSFWorkbook(is);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.getSheet("Trabajadores");
            assertThat(sheet).isNotNull();

            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(0);
            Map<String, Integer> cols = new LinkedHashMap<>();
            for (int c = 0; c < header.getLastCellNum(); c++) {
                Cell cell = header.getCell(c);
                if (cell != null) {
                    cols.put(formatter.formatCellValue(cell).trim().toLowerCase(Locale.ROOT), c);
                }
            }

            Row newRow = sheet.createRow(sheet.getLastRowNum() + 1);
            setCell(newRow, cols, "id", id);
            setCell(newRow, cols, "alias", alias);
            setCell(newRow, cols, "rol", rol);
            setCell(newRow, cols, "cuadrilla", cuadrilla);
            setCell(newRow, cols, "consentimiento", consentimiento);
            setCell(newRow, cols, "fecha_consentimiento", "2026-12-19");

            workbook.write(out);
            return out.toByteArray();
        }
    }

    private void setCell(Row row, Map<String, Integer> cols, String header, String value) {
        Integer idx = cols.get(header);
        if (idx != null && value != null) {
            row.createCell(idx).setCellValue(value);
        }
    }

    private Path resolveDocsDir() {
        Path p1 = Path.of("../docs").toAbsolutePath().normalize();
        if (Files.isDirectory(p1)) {
            return p1;
        }
        return Path.of("docs").toAbsolutePath().normalize();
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

    private HttpResponse<String> httpDelete(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .DELETE()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpDeleteJson(String path, String jsonBody) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method("DELETE", HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpPostMultipart(
            String path,
            String fieldName,
            String filename,
            byte[] content
    ) throws Exception {
        String boundary = "----GremtechQABoundary" + System.nanoTime();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + filename + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write("Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet\r\n\r\n"
                .getBytes(StandardCharsets.UTF_8));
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