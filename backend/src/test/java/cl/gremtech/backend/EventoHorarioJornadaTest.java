package cl.gremtech.backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "gremtech.eventos.solo-horario-jornada=true")
class EventoHorarioJornadaTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void eventoFueraDeHorarioJornada_esRechazadoCon400YCampoHora() throws Exception {
        String payload = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T23:30:00.000-03:00",
                  "camara": "cam-01",
                  "fuente": "webcam",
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
                .andExpect(jsonPath("$.errores[*].campo", hasItem("hora")));
    }

    @Test
    void eventoDentroDeHorarioJornada_retorna201Created() throws Exception {
        String payload = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T11:30:00.000-03:00",
                  "camara": "cam-01",
                  "fuente": "webcam",
                  "zona": "Z-B",
                  "personas": [],
                  "peligros": []
                }
                """;

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok", is(true)))
                .andExpect(jsonPath("$.hora", is(11)));
    }
}
