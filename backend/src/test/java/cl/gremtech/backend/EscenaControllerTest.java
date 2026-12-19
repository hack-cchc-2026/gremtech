package cl.gremtech.backend;

import cl.gremtech.backend.escena.EscenaService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Escenas del peligro (contrato v1.3, 4b): entrada, alerta con `escena_id`, lista sin imágenes, estado,
 * retención e impacto con un motor simulado (nunca el ejemplo).
 * Cada prueba usa una zona o una hora distinta para no chocar con el cooldown de 30 s de las alertas.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EscenaControllerTest {

    private static final AtomicBoolean MOTOR_ARRIBA = new AtomicBoolean(true);
    private static final AtomicBoolean MOTOR_RESPONDE_EJEMPLO = new AtomicBoolean(false);
    private static final AtomicReference<String> ULTIMO_SIMULAR = new AtomicReference<>();
    /** null = el peligro sube el riesgo; "plan" = el plan ya trae el factor (da igual); "vacia" = celda sin personas. */
    private static final AtomicReference<String> MOTOR_SIN_EFECTO = new AtomicReference<>();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static HttpServer motor;
    private static String motorUrl;

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EscenaService escenaService;

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) throws IOException {
        iniciarMotor();
        registry.add("gremtech.motor.base-url", () -> motorUrl);
    }

    @BeforeEach
    void reiniciarMotor() {
        MOTOR_ARRIBA.set(true);
        MOTOR_RESPONDE_EJEMPLO.set(false);
        MOTOR_SIN_EFECTO.set(null);
    }

    @AfterAll
    static void detenerMotor() {
        if (motor != null) {
            motor.stop(0);
            motor = null;
        }
    }

    // ---- entrada ----

    @Test
    void post_guardaLaEscenaYEmiteLaAlertaConEscenaIdPorWs() throws Exception {
        ColaWs ws = conectarWs("cliente=web&rol=supervisor");
        try {
            esperarSesionWs();
            String id = crear(escena("Z-A", "10:01"));

            JsonNode alertaWs = ws.esperarAlerta("PELIGRO_EN_PASO", Duration.ofSeconds(5));
            assertThat(alertaWs.path("escena_id").asString()).isEqualTo(id);
            assertThat(alertaWs.path("severidad").asString()).isEqualTo("media");
            assertThat(alertaWs.path("zona").asString()).isEqualTo("Z-A");
            assertThat(alertaWs.path("mensaje").asString()).isEqualTo("Silla en zona de paso en Z-A");
            assertThat(alertaWs.path("destinatarios").toString()).isEqualTo("[\"supervisor\",\"prevencionista\"]");

            // la escena guardó el id de la alerta y la lista de alertas lleva el escena_id
            mockMvc.perform(get("/api/escenas/" + id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.alerta_id", is(alertaWs.path("id").asString())));
            mockMvc.perform(get("/api/alertas").param("zona", "Z-A"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].escena_id", hasItem(id)));
        } finally {
            ws.cerrar();
        }
    }

    @Test
    void post_respondeCreatedConIdYHora() throws Exception {
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON)
                        .content(escena("Z-B", "10:02").toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok", is(true)))
                .andExpect(jsonPath("$.id", matchesPattern("E-\\d{4,}")))
                .andExpect(jsonPath("$.zona", is("Z-B")))
                .andExpect(jsonPath("$.hora", is(10)))
                .andExpect(jsonPath("$.alerta_id", matchesPattern("A-\\d{4,}")));
    }

    @Test
    void post_sinZonaDevuelve400ConElFormatoDeError() throws Exception {
        ObjectNode sinZona = escena("Z-C", "10:03");
        sinZona.remove("zona");
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON).content(sinZona.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("zona")));
    }

    @Test
    void post_zonaDesconocidaDevuelve400() throws Exception {
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON)
                        .content(escena("Z-ZZ", "10:04").toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("zona")));
    }

    @Test
    void post_soloAceptaSillaOEscalera() throws Exception {
        ObjectNode otro = escena("Z-C", "10:05");
        ((ObjectNode) otro.withArray("peligros").get(0)).put("codigo", "PELIGRO:CARGA");
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON).content(otro.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("peligros[0].codigo")));

        ObjectNode vacio = escena("Z-C", "10:06");
        vacio.set("peligros", objectMapper.createArrayNode());
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON).content(vacio.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("peligros")));
    }

    @Test
    void post_rechazaImagenesQueNoSonBase64PuroNiJpegNiPng() throws Exception {
        ObjectNode dataUri = escena("Z-C", "10:07");
        dataUri.put("fondo_jpg", "data:image/jpeg;base64," + dataUri.path("fondo_jpg").asString());
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON).content(dataUri.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("fondo_jpg")));

        ObjectNode noJpeg = escena("Z-C", "10:08");
        // un PNG en el campo del JPEG: el cuadro original no debe colarse como "fondo"
        noJpeg.put("fondo_jpg", noJpeg.path("profundidad_png").asString());
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON).content(noJpeg.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("fondo_jpg")));

        ObjectNode noBase64 = escena("Z-C", "10:09");
        noBase64.put("profundidad_png", "esto no es base64 !!");
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON).content(noBase64.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("profundidad_png")));
    }

    @Test
    void post_conJsonInvalidoDevuelve400() throws Exception {
        mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON).content("{no es json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo", is("JSON_INVALIDO")));
    }

    @Test
    void ids_sonSecuenciales() throws Exception {
        String a = crear(escena("Z-D", "10:10"));
        String b = crear(escena("Z-D", "10:11"));
        assertThat(a).matches("E-\\d{4,}");
        assertThat(Integer.parseInt(b.substring(2))).isEqualTo(Integer.parseInt(a.substring(2)) + 1);
    }

    // ---- lectura ----

    @Test
    void lista_noTraeImagenesYFiltraPorZonaYEstado() throws Exception {
        String id = crear(escena("Z-B", "10:12"));

        MvcResult res = mockMvc.perform(get("/api/escenas").param("zona", "Z-B").param("estado", "abierta"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(id)))
                .andReturn();
        JsonNode lista = objectMapper.readTree(res.getResponse().getContentAsString());
        for (JsonNode fila : lista) {
            assertThat(fila.has("fondo_jpg")).isFalse();
            assertThat(fila.has("profundidad_png")).isFalse();
            assertThat(fila.path("zona").asString()).isEqualTo("Z-B");
            assertThat(fila.path("estado").asString()).isEqualTo("abierta");
        }
        JsonNode fila = lista.valueStream().filter(n -> id.equals(n.path("id").asString())).findFirst().orElseThrow();
        assertThat(fila.path("peligros").get(0).path("codigo").asString()).isEqualTo("silla");
        assertThat(fila.path("alerta_id").asString()).startsWith("A-");
        assertThat(fila.path("es_ejemplo").asBoolean()).isTrue();

        // otra zona o la fecha de otro día no la traen
        assertThat(ids(mockMvc.perform(get("/api/escenas").param("zona", "Z-D")).andReturn().getResponse()
                .getContentAsString())).doesNotContain(id);
        assertThat(ids(mockMvc.perform(get("/api/escenas").param("fecha", "2026-12-18")).andReturn().getResponse()
                .getContentAsString())).doesNotContain(id);
        assertThat(ids(mockMvc.perform(get("/api/escenas").param("fecha", "2026-12-19")).andReturn().getResponse()
                .getContentAsString())).contains(id);
    }

    @Test
    void lista_conFiltrosInvalidosDevuelve400() throws Exception {
        mockMvc.perform(get("/api/escenas").param("estado", "rara"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("estado")));
        mockMvc.perform(get("/api/escenas").param("fecha", "ayer"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("fecha")));
    }

    @Test
    void get_devuelveLaEscenaCompletaConImagenesYMarcaIlustrativa() throws Exception {
        ObjectNode peticion = escena("Z-C", "10:13");
        String id = crear(peticion);
        mockMvc.perform(get("/api/escenas/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(id)))
                .andExpect(jsonPath("$.zona", is("Z-C")))
                .andExpect(jsonPath("$.estado", is("abierta")))
                .andExpect(jsonPath("$.ilustrativa", is(true)))
                .andExpect(jsonPath("$.fondo_jpg", is(peticion.path("fondo_jpg").asString())))
                .andExpect(jsonPath("$.profundidad_png", is(peticion.path("profundidad_png").asString())))
                .andExpect(jsonPath("$.profundidad_ancho", is(peticion.path("profundidad_ancho").asInt())))
                .andExpect(jsonPath("$.peligros[0].caja.length()", is(4)));
    }

    @Test
    void get_escenaInexistenteDevuelve404() throws Exception {
        mockMvc.perform(get("/api/escenas/E-9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo", is("NOT_FOUND")));
    }

    // ---- estado ----

    @Test
    void patch_despejadaCambiaElEstadoSinTocarLaAlerta() throws Exception {
        String id = crear(escena("Z-D", "10:14"));
        mockMvc.perform(patch("/api/escenas/" + id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\":\"despejada\",\"motivo\":\"se retiró la silla\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado", is("despejada")))
                .andExpect(jsonPath("$.motivo", is("se retiró la silla")));

        String alertaId = objectMapper.readTree(mockMvc.perform(get("/api/escenas/" + id)).andReturn()
                .getResponse().getContentAsString()).path("alerta_id").asString();
        assertThat(alertaDeLista("Z-D", alertaId).path("falso_positivo").asBoolean()).isFalse();
    }

    @Test
    void patch_falsoPositivoSinMotivoEs400YNoCambiaNada() throws Exception {
        String id = crear(escena("Z-D", "10:20"));

        for (String cuerpo : new String[] {"{\"estado\":\"falso_positivo\"}",
                "{\"estado\":\"falso_positivo\",\"motivo\":\"   \"}"}) {
            mockMvc.perform(patch("/api/escenas/" + id).contentType(MediaType.APPLICATION_JSON).content(cuerpo))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errores[0].campo", is("motivo")));
        }
        mockMvc.perform(get("/api/escenas/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado", is("abierta")));
    }

    @Test
    void patch_falsoPositivoTambienMarcaLaAlerta() throws Exception {
        String id = crear(escena("Z-D", "10:15"));
        String alertaId = objectMapper.readTree(mockMvc.perform(get("/api/escenas/" + id)).andReturn()
                .getResponse().getContentAsString()).path("alerta_id").asString();

        mockMvc.perform(patch("/api/escenas/" + id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\":\"falso_positivo\",\"motivo\":\"era un cartel\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado", is("falso_positivo")));

        JsonNode alerta = alertaDeLista("Z-D", alertaId);
        assertThat(alerta.path("falso_positivo").asBoolean()).isTrue();
        assertThat(alerta.path("motivo_falso_positivo").asString()).isEqualTo("era un cartel");
    }

    @Test
    void patch_conEstadoInvalidoDevuelve400YEscenaInexistente404() throws Exception {
        String id = crear(escena("Z-A", "10:16"));
        mockMvc.perform(patch("/api/escenas/" + id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\":\"resuelta\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores[*].campo", hasItem("estado")));
        mockMvc.perform(patch("/api/escenas/E-9999").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\":\"despejada\"}"))
                .andExpect(status().isNotFound());
    }

    // ---- retención ----

    @Test
    void retencion_borraLasEscenasDeMasDeLaVentana() throws Exception {
        ObjectNode vieja = escena("Z-A", "10:17");
        vieja.put("ts", "2020-01-01T10:00:00.000-03:00");
        String idVieja = crear(vieja);
        String idNueva = crear(escena("Z-A", "10:18"));

        // la nueva tiene ts de 2026: la ventana (24 h desde ahora) la deja o la borra según la fecha del reloj;
        // lo que importa es que la de 2020 se va siempre y que purgar() informa cuántas borró
        int borradas = escenaService.purgar();
        assertThat(borradas).isGreaterThanOrEqualTo(1);
        mockMvc.perform(get("/api/escenas/" + idVieja)).andExpect(status().isNotFound());
        assertThat(idNueva).isNotEqualTo(idVieja);
    }

    // ---- impacto (motor simulado) ----

    @Test
    void impacto_traeConYSinDelMotorYLosFactoresCriterio() throws Exception {
        String id = crear(escena("Z-B", "11:20"));

        MvcResult res = mockMvc.perform(get("/api/escenas/" + id + "/impacto"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode r = objectMapper.readTree(res.getResponse().getContentAsString());

        assertThat(r.path("escena_id").asString()).isEqualTo(id);
        assertThat(r.path("zona").asString()).isEqualTo("Z-B");
        assertThat(r.path("hora").asInt()).isEqualTo(11);
        // las cifras salen del motor simulado: 0,0010 con peligro y 0,0004 sin él
        assertThat(r.path("con").path("prob").asDouble()).isEqualTo(0.0010);
        assertThat(r.path("sin").path("prob").asDouble()).isEqualTo(0.0004);
        assertThat(r.path("con").path("indice").asDouble()).isEqualTo(2.5);
        assertThat(r.path("sin").path("indice").asDouble()).isEqualTo(1.0);
        // (2,5 - 1,0) / 2,5, sobre el índice de la celda
        assertThat(r.path("reduccion_pct").asDouble()).isEqualTo(60.0);
        assertThat(r.path("sin_efecto").isNull()).isTrue();
        assertThat(r.path("lectura").asString()).contains("baja 60,0 %");
        assertThat(r.path("n_sim").asInt()).isEqualTo(5000);

        ArrayNode factores = (ArrayNode) r.path("factores_criterio");
        assertThat(factores).hasSize(1);
        assertThat(factores.get(0).path("codigo").asString()).isEqualTo("silla");
        assertThat(factores.get(0).path("factor").asString()).isEqualTo("maquina_carga");
        assertThat(factores.get(0).path("multiplicador").asDouble()).isEqualTo(2.5);
        assertThat(factores.get(0).path("tipo").asString()).isEqualTo("criterio");
        assertThat(factores.get(0).path("con_fuente").asBoolean()).isFalse();
        assertThat(r.path("nota").asString()).contains("no es la probabilidad absoluta");

        // el motor recibió el mismo observado dos veces, la segunda sin 'silla' en la celda
        JsonNode ultima = objectMapper.readTree(ULTIMO_SIMULAR.get());
        JsonNode fila = ultima.path("observado").valueStream()
                .filter(o -> "Z-B".equals(o.path("zona").asString()) && o.path("hora").asInt() == 11)
                .findFirst().orElseThrow();
        assertThat(fila.path("peligros")).isEmpty();
    }

    @Test
    void impacto_siElPlanYaTraeElFactorLoDiceEnVezDeInventarUnaReduccion() throws Exception {
        String id = crear(escena("Z-B", "11:24"));
        MOTOR_SIN_EFECTO.set("plan");
        JsonNode r = objectMapper.readTree(mockMvc.perform(get("/api/escenas/" + id + "/impacto"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(r.path("reduccion_pct").asDouble()).isEqualTo(0.0);
        assertThat(r.path("sin_efecto").asString()).isEqualTo("factor_ya_en_plan");
        assertThat(r.path("lectura").asString()).contains("el plan ya incluye el factor maquina_carga");
    }

    @Test
    void impacto_enUnaCeldaSinPersonasLoDiceAsi() throws Exception {
        String id = crear(escena("Z-D", "11:25"));
        MOTOR_SIN_EFECTO.set("vacia");
        JsonNode r = objectMapper.readTree(mockMvc.perform(get("/api/escenas/" + id + "/impacto"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(r.path("sin_efecto").asString()).isEqualTo("sin_personas");
        assertThat(r.path("lectura").asString()).contains("No hay personas en esta celda");
    }

    @Test
    void impacto_aLaHoraDeColacionNoCambiaLaCifra() throws Exception {
        String id = crear(escena("Z-D", "13:10"));
        MOTOR_SIN_EFECTO.set("plan");
        JsonNode r = objectMapper.readTree(mockMvc.perform(get("/api/escenas/" + id + "/impacto"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(r.path("sin_efecto").asString()).isEqualTo("colacion");
    }

    @Test
    void impacto_conEscaleraUsaElFactorAltura() throws Exception {
        ObjectNode peticion = escena("Z-C", "11:21");
        ((ObjectNode) peticion.withArray("peligros").get(0)).put("codigo", "escalera");
        String id = crear(peticion);
        JsonNode r = objectMapper.readTree(mockMvc.perform(get("/api/escenas/" + id + "/impacto"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(r.path("factores_criterio").get(0).path("factor").asString()).isEqualTo("altura");
        assertThat(r.path("factores_criterio").get(0).path("multiplicador").asDouble()).isEqualTo(3.0);
    }

    @Test
    void impacto_siElMotorNoRespondeDa502YNoUsaElEjemplo() throws Exception {
        String id = crear(escena("Z-B", "11:22"));
        MOTOR_ARRIBA.set(false);
        mockMvc.perform(get("/api/escenas/" + id + "/impacto"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("MOTOR_NO_DISPONIBLE")));
    }

    @Test
    void impacto_siElMotorRespondeUnEjemploDa502() throws Exception {
        String id = crear(escena("Z-B", "11:23"));
        MOTOR_RESPONDE_EJEMPLO.set(true);
        mockMvc.perform(get("/api/escenas/" + id + "/impacto"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.codigo", is("MOTOR_NO_DISPONIBLE")));
    }

    @Test
    void impacto_fueraDeLaJornadaDa409() throws Exception {
        ObjectNode tarde = escena("Z-B", "20:00");
        String id = crear(tarde);
        mockMvc.perform(get("/api/escenas/" + id + "/impacto"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.mensaje", org.hamcrest.Matchers.containsString("fuera de la jornada")));
    }

    @Test
    void impacto_escenaInexistenteDa404() throws Exception {
        mockMvc.perform(get("/api/escenas/E-9999/impacto")).andExpect(status().isNotFound());
    }

    // ---- ayudas ----

    private String crear(ObjectNode peticion) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/escenas").contentType(MediaType.APPLICATION_JSON)
                        .content(peticion.toString()))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("id").asString();
    }

    private java.util.List<String> ids(String json) throws Exception {
        return objectMapper.readTree(json).valueStream().map(n -> n.path("id").asString()).toList();
    }

    private JsonNode alertaDeLista(String zona, String alertaId) throws Exception {
        JsonNode alertas = objectMapper.readTree(mockMvc.perform(get("/api/alertas").param("zona", zona))
                .andReturn().getResponse().getContentAsString());
        return alertas.valueStream().filter(a -> alertaId.equals(a.path("id").asString())).findFirst().orElseThrow();
    }

    /** Escena de ejemplo del repo (sintética, sin personas) con otra zona y otra hora. */
    private static ObjectNode escena(String zona, String hhmm) throws IOException {
        ObjectNode base = (ObjectNode) MAPPER.readTree(Files.readString(rutaEjemplo("escena.json"), StandardCharsets.UTF_8));
        base.put("zona", zona);
        base.put("ts", "2026-12-19T" + hhmm + ":00.000-03:00");
        return base;
    }

    private static Path rutaEjemplo(String archivo) {
        Path a = Path.of("..", "docs", "ejemplos", archivo);
        return Files.exists(a) ? a : Path.of("docs", "ejemplos", archivo);
    }

    // ---- motor simulado: /simular y /fuentes ----

    private static synchronized void iniciarMotor() throws IOException {
        if (motor != null) {
            return;
        }
        motor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        motor.setExecutor(Executors.newCachedThreadPool());
        motor.createContext("/simular", EscenaControllerTest::simular);
        motor.createContext("/fuentes", EscenaControllerTest::fuentes);
        motor.start();
        motorUrl = "http://127.0.0.1:" + motor.getAddress().getPort();
    }

    /** Una celda por cada fila de `observado`: 0,0010 si trae peligros y 0,0004 si no. */
    private static void simular(HttpExchange ex) throws IOException {
        String cuerpo = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (!MOTOR_ARRIBA.get()) {
            responder(ex, 503, "{\"detalle\":\"caído\"}");
            return;
        }
        ULTIMO_SIMULAR.set(cuerpo);
        ObjectNode salida = MAPPER.createObjectNode();
        salida.put("es_ejemplo", MOTOR_RESPONDE_EJEMPLO.get());
        salida.put("n_sim", 5000);
        salida.put("semilla", 42);
        ArrayNode celdas = salida.putArray("celdas");
        for (JsonNode fila : MAPPER.readTree(cuerpo).path("observado")) {
            boolean conPeligro = fila.path("peligros").size() > 0 && MOTOR_SIN_EFECTO.get() == null;
            ObjectNode c = celdas.addObject();
            c.put("zona", fila.path("zona").asString());
            c.put("hora", fila.path("hora").asInt());
            c.put("personas", "vacia".equals(MOTOR_SIN_EFECTO.get()) ? 0 : Math.max(3, fila.path("personas").asInt()));
            c.put("prob", conPeligro ? 0.0010 : 0.0004);
            c.put("prob_caida", conPeligro ? 0.0006 : 0.0003);
            c.put("prob_golpe", conPeligro ? 0.0004 : 0.0001);
            c.put("indice", conPeligro ? 2.5 : 1.0);
        }
        responder(ex, 200, MAPPER.writeValueAsString(salida));
    }

    private static void fuentes(HttpExchange ex) throws IOException {
        if (!MOTOR_ARRIBA.get()) {
            responder(ex, 503, "{}");
            return;
        }
        ObjectNode salida = MAPPER.createObjectNode();
        ArrayNode ps = salida.putArray("parametros");
        parametro(ps, "altura", 3.0);
        parametro(ps, "maquina_carga", 2.5);
        responder(ex, 200, MAPPER.writeValueAsString(salida));
    }

    private static void parametro(ArrayNode ps, String id, double valor) {
        ObjectNode p = ps.addObject();
        p.put("id", id);
        p.put("valor", valor);
        p.put("tipo", "criterio");
        p.put("con_fuente", false);
        p.put("fuente", "Criterio del equipo (sin fuente)");
    }

    private static void responder(HttpExchange ex, int codigo, String cuerpo) throws IOException {
        byte[] bytes = cuerpo.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(codigo, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    // ---- WebSocket mínimo ----

    /** El servidor registra la sesión un instante después del apretón de manos: se espera antes de publicar. */
    private void esperarSesionWs() throws Exception {
        long limite = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < limite) {
            JsonNode estado = objectMapper.readTree(mockMvc.perform(get("/api/ws/estado"))
                    .andReturn().getResponse().getContentAsString());
            if (estado.path("sesiones_activas").asInt(0) >= 1) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("El servidor no registró la sesión WS");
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
        private final StringBuilder fragmento = new StringBuilder();
        private volatile WebSocket ws;

        private ColaWs(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        JsonNode esperarAlerta(String codigo, Duration espera) throws Exception {
            long limite = System.nanoTime() + espera.toNanos();
            while (true) {
                long resto = limite - System.nanoTime();
                String raw = resto > 0 ? cola.poll(resto, TimeUnit.NANOSECONDS) : null;
                if (raw == null) {
                    throw new AssertionError("No llegó la alerta " + codigo + " por WS");
                }
                JsonNode n = mapper.readTree(raw);
                if ("alerta".equals(n.path("tipo").asString()) && codigo.equals(n.path("codigo").asString())) {
                    return n;
                }
            }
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
