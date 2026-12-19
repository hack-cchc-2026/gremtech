package cl.gremtech.backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EventoControllerValidationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void postObservacionEjemplo_persisteEventoGeneraAlertasYRespetaCooldown() throws Exception {
        String payload = Files.readString(Path.of("../docs/ejemplos/observacion.json"));

        MvcResult firstResult = mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok", is(true)))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.zona", is("Z-B")))
                .andExpect(jsonPath("$.fuente", is("webcam")))
                .andExpect(jsonPath("$.personas_count", is(2)))
                .andExpect(jsonPath("$.peligros_count", is(2)))
                .andExpect(jsonPath("$.alertas_generadas", greaterThan(0)))
                .andExpect(jsonPath("$.alertas[0].id", startsWith("A-")))
                .andReturn();

        JsonNode firstJson = objectMapper.readTree(firstResult.getResponse().getContentAsString());
        long eventoId = firstJson.get("id").asLong();
        assertThat(eventoId).isPositive();

        // Verificar que GET /api/eventos?zona=Z-B devuelve el evento persistido
        mockMvc.perform(get("/api/eventos").param("zona", "Z-B"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) eventoId)))
                .andExpect(jsonPath("$[0].zona", is("Z-B")));

        // Segundo POST identico inmediato debe respetar cooldown de 30s (0 alertas duplicadas)
        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok", is(true)))
                .andExpect(jsonPath("$.alertas_generadas", is(0)))
                .andExpect(jsonPath("$.alertas", empty()));
    }

    @Test
    void alertaDePersona_noSeRepitePorCambioDeTrackDentroDeCincoMinutos() throws Exception {
        // El seguimiento le cambia el número a la misma persona: SIN_CASCO no debe repetirse por eso.
        mockMvc.perform(post("/api/eventos").contentType(MediaType.APPLICATION_JSON)
                        .content(eventoSinCasco("2026-12-19T14:10:00.000-03:00", 501)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas[*].codigo", hasItem("SIN_CASCO")));

        mockMvc.perform(post("/api/eventos").contentType(MediaType.APPLICATION_JSON)
                        .content(eventoSinCasco("2026-12-19T14:10:40.000-03:00", 502)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas[*].codigo", not(hasItem("SIN_CASCO"))));

        mockMvc.perform(post("/api/eventos").contentType(MediaType.APPLICATION_JSON)
                        .content(eventoSinCasco("2026-12-19T14:16:00.000-03:00", 503)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas[*].codigo", hasItem("SIN_CASCO")));
    }

    @Test
    void alertaDePersona_esUnicaMientrasLaSituacionSigueAlaVista_yTraePlanDeAccion() throws Exception {
        // Alguien sin casco a la vista durante 20 minutos (un evento cada 3 min, con track distinto):
        // una sola alerta. Antes la espera contaba desde la primera y avisaba de nuevo cada 5 min.
        MvcResult primera = mockMvc.perform(post("/api/eventos").contentType(MediaType.APPLICATION_JSON)
                        .content(eventoSinCasco("2026-12-19T15:00:00.000-03:00", 601, "Z-C")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas[?(@.codigo == 'SIN_CASCO')].plan_accion.responsable", hasItem("supervisor")))
                .andExpect(jsonPath("$.alertas[?(@.codigo == 'SIN_CASCO')].plan_accion.plazo", hasItem("inmediato")))
                .andReturn();
        JsonNode alertas = objectMapper.readTree(primera.getResponse().getContentAsString()).path("alertas");
        JsonNode sinCasco = alertas.valueStream().filter(a -> "SIN_CASCO".equals(a.path("codigo").asString())).findFirst().orElseThrow();
        assertThat(sinCasco.path("plan_accion").path("pasos").size()).isGreaterThanOrEqualTo(3);
        assertThat(sinCasco.path("plan_accion").path("pasos").get(0).asString()).contains("casco");
        assertThat(sinCasco.path("plan_accion").has("normativa")).isTrue();

        for (int minuto = 3; minuto <= 20; minuto += 3) {
            mockMvc.perform(post("/api/eventos").contentType(MediaType.APPLICATION_JSON)
                            .content(eventoSinCasco("2026-12-19T15:%02d:00.000-03:00".formatted(minuto), 601 + minuto, "Z-C")))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.alertas[*].codigo", not(hasItem("SIN_CASCO"))));
        }

        // Deja de verse más de 5 minutos y reaparece: es una situación nueva y vuelve a avisar.
        mockMvc.perform(post("/api/eventos").contentType(MediaType.APPLICATION_JSON)
                        .content(eventoSinCasco("2026-12-19T15:30:00.000-03:00", 650, "Z-C")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.alertas[*].codigo", hasItem("SIN_CASCO")));

        // La lista de alertas también trae el plan.
        mockMvc.perform(get("/api/alertas").param("zona", "Z-C"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.codigo == 'SIN_CASCO')].plan_accion.responsable", hasItem("supervisor")));
    }

    private static String eventoSinCasco(String ts, int track) {
        return eventoSinCasco(ts, track, "Z-D");
    }

    private static String eventoSinCasco(String ts, int track, String zona) {
        return """
                {
                  "tipo": "observacion",
                  "ts": "%s",
                  "camara": "cam-01",
                  "fuente": "webcam",
                  "zona": "%s",
                  "fps": 8.0,
                  "personas": [
                    {"track": %d, "trabajador": null, "rol": null, "consentimiento": false,
                     "casco": false, "color_casco": null, "chaleco": true, "cerca_de": []}
                  ],
                  "peligros": []
                }
                """.formatted(ts, zona, track);
    }

    @Test
    void postEventoNocturno_esAceptadoPorDefectoCuandoSoloHorarioJornadaEsFalse() throws Exception {
        String payload = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-18T23:30:00.000-03:00",
                  "camara": "cam-01",
                  "fuente": "webcam",
                  "zona": "Z-A",
                  "fps": 12.5,
                  "personas": [],
                  "peligros": []
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok", is(true)))
                .andExpect(jsonPath("$.hora", is(23)))
                .andExpect(jsonPath("$.fecha", is("2026-12-18")));
    }

    @Test
    void postEventoConPeligrosDocxYFuenteOmitida_esAceptadoConFuenteDefaultWebcam() throws Exception {
        String payload = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T10:15:00.000-03:00",
                  "camara": "cam-02",
                  "zona": "Z-C",
                  "personas": [
                    {
                      "track": 101,
                      "trabajador": "W-002",
                      "rol": "operador_maquinaria",
                      "consentimiento": true,
                      "casco": true,
                      "color_casco": "amarillo",
                      "chaleco": true,
                      "cerca_de": ["PELIGRO:ZANJA", "MAQ:EXCAVADORA"]
                    }
                  ],
                  "peligros": [
                    {"codigo": "PELIGRO:ZANJA", "fuente": "qr"},
                    {"codigo": "MAQ:EXCAVADORA", "fuente": "detector"}
                  ]
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok", is(true)))
                .andExpect(jsonPath("$.fuente", is("webcam")))
                .andExpect(jsonPath("$.peligros_count", is(2)));
    }

    @Test
    void postFechaInexistente_retorna400ErrorValidacion() throws Exception {
        String payload = """
                {
                  "tipo": "observacion",
                  "ts": "2026-02-30T11:42:05.120-03:00",
                  "camara": "cam-01",
                  "zona": "Z-B",
                  "personas": [],
                  "peligros": []
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores", not(empty())))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("ts")));
    }

    @Test
    void postFechaFueraDeRango_retorna400ErrorValidacion() throws Exception {
        String payload = """
                {
                  "tipo": "observacion",
                  "ts": "1999-01-01T11:00:00.000-03:00",
                  "camara": "cam-01",
                  "zona": "Z-B",
                  "personas": [],
                  "peligros": []
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores", not(empty())))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("fecha")));
    }

    @Test
    void postHoraInvalidaYSinOffset_retornan400() throws Exception {
        String horaInvalida = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T25:99:00.000-03:00",
                  "camara": "cam-01",
                  "zona": "Z-B",
                  "personas": [],
                  "peligros": []
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(horaInvalida))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("ts")));

        String sinOffset = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T11:42:05",
                  "camara": "cam-01",
                  "zona": "Z-B",
                  "personas": [],
                  "peligros": []
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sinOffset))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("ts")));
    }

    @Test
    void postZonaInvalida_nullVaciaODesconocida_retorna400ConCampoZona() throws Exception {
        String[] zonasInvalidas = {"null", "\"\"", "\"Z-99\""};

        for (String zonaJson : zonasInvalidas) {
            String payload = """
                    {
                      "tipo": "observacion",
                      "ts": "2026-12-19T11:42:05.120-03:00",
                      "camara": "cam-01",
                      "zona": %s,
                      "personas": [],
                      "peligros": []
                    }
                    """.formatted(zonaJson);

            mockMvc.perform(post("/api/eventos")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.ok", is(false)))
                    .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                    .andExpect(jsonPath("$.errores[*].campo", hasItem("zona")));
        }
    }

    @Test
    void postPersonasInvalidas_retorna400ReportandoCamposPersonas() throws Exception {
        // personas: null
        String personasNull = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T11:42:05.120-03:00",
                  "camara": "cam-01",
                  "zona": "Z-B",
                  "personas": null,
                  "peligros": []
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(personasNull))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas")));

        // track negativo, duplicado, faltantes casco/chaleco/consentimiento, consentimiento sin trabajador, rol invalido, cerca_de invalido
        String personasInvalidas = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T11:42:05.120-03:00",
                  "camara": "cam-01",
                  "zona": "Z-B",
                  "personas": [
                    {
                      "track": -1,
                      "trabajador": null,
                      "rol": "arquitecto",
                      "consentimiento": true,
                      "casco": null,
                      "chaleco": null,
                      "cerca_de": ["fuego"]
                    },
                    {
                      "track": 5,
                      "trabajador": "W-001",
                      "rol": "constructor",
                      "consentimiento": null,
                      "casco": true,
                      "chaleco": true,
                      "cerca_de": []
                    },
                    {
                      "track": 5,
                      "trabajador": "W-002",
                      "rol": "constructor",
                      "consentimiento": true,
                      "casco": true,
                      "chaleco": true,
                      "cerca_de": []
                    }
                  ],
                  "peligros": []
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(personasInvalidas))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas[0].track")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas[0].casco")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas[0].chaleco")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas[0].trabajador")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas[0].rol")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas[0].cerca_de[0]")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas[1].consentimiento")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("personas[2].track")));
    }

    @Test
    void postPeligrosInvalidos_retorna400ReportandoCamposPeligros() throws Exception {
        // peligros: null
        String peligrosNull = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T11:42:05.120-03:00",
                  "camara": "cam-01",
                  "zona": "Z-B",
                  "personas": [],
                  "peligros": null
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(peligrosNull))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("peligros")));

        // codigo desconocido y fuente invalida
        String peligrosInvalidos = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T11:42:05.120-03:00",
                  "camara": "cam-01",
                  "zona": "Z-B",
                  "personas": [],
                  "peligros": [
                    {"codigo": "fuego", "fuente": "manual"}
                  ]
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(peligrosInvalidos))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("peligros[0].codigo")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("peligros[0].fuente")));
    }

    @Test
    void postJsonMalformado_retorna400ConApiErrorResponseEstructurado() throws Exception {
        String malformed = "{ \"tipo\": \"observacion\", \"ts\": ";

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(malformed))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("JSON_INVALIDO")))
                .andExpect(jsonPath("$.mensaje", containsString("JSON")))
                .andExpect(jsonPath("$.ts").isString())
                .andExpect(jsonPath("$.errores").isArray());
    }
}
