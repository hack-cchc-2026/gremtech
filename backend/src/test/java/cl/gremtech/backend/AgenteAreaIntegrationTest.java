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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AgenteAreaIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void areaPideInspeccionYLaConversacionQuedaDisponible() throws Exception {
        String area = """
                {
                  "tipo": "area",
                  "ts": "2026-12-19T11:50:00.000-03:00",
                  "camara": "cam-area",
                  "fuente": "area",
                  "fps": 9.5,
                  "zonas": [
                    {
                      "zona": "Z-C",
                      "personas": 4,
                      "maquinaria": {"montacargas": 1},
                      "peligros": ["material_desordenado"],
                      "altura_persona_px": 21,
                      "detalle_suficiente": false
                    }
                  ]
                }
                """;

        MvcResult areaResult = mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(area))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.zonas_count").value(1))
                .andReturn();

        MvcResult conversacionResult = mockMvc.perform(get("/api/agentes/conversacion")
                        .param("zona", "Z-C")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode conversacion = objectMapper.readTree(conversacionResult.getResponse().getContentAsString());
        assertThat(conversacion.isArray()).isTrue();
        assertThat(conversacion.size()).isGreaterThanOrEqualTo(1);
        boolean encontroPideInspeccion = false;
        for (JsonNode mensaje : conversacion) {
            if ("pide_inspeccion".equals(mensaje.path("accion").asText())) {
                encontroPideInspeccion = true;
                assertThat(mensaje.path("modelo").asText()).isEqualTo("plantilla");
                break;
            }
        }
        assertThat(encontroPideInspeccion).isTrue();
    }

    @Test
    void acuseCumplidaPersisteHallazgos() throws Exception {
        MvcResult instruccionResult = mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tipo": "area",
                                  "ts": "2026-12-19T12:00:00.000-03:00",
                                  "camara": "cam-area",
                                  "fuente": "area",
                                  "fps": 8,
                                  "zonas": [
                                    {
                                      "zona": "Z-C",
                                      "personas": 4,
                                      "maquinaria": {"montacargas": 1},
                                      "peligros": [],
                                      "altura_persona_px": 20,
                                      "detalle_suficiente": false
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();

        MvcResult conversacionResult = mockMvc.perform(get("/api/agentes/conversacion")
                        .param("zona", "Z-C")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode conversacion = objectMapper.readTree(conversacionResult.getResponse().getContentAsString());
        String instruccionId = conversacion.get(0).get("refs").get("instruccion_id").asText();

        mockMvc.perform(post("/api/instrucciones/" + instruccionId + "/acuse")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "estado": "cumplida",
                                  "camara": "cam-01",
                                  "ts": "2026-12-19T12:03:00.000-03:00",
                                  "hallazgos": ["A-0004"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("cumplida"))
                .andExpect(jsonPath("$.hallazgos[0]").value("A-0004"));
    }
}
