package cl.gremtech.backend;

import cl.gremtech.backend.evento.EventoValidator;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.restriccion.RestriccionEntity;
import cl.gremtech.backend.restriccion.RestriccionRepository;
import cl.gremtech.backend.riesgo.MotorClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "gremtech.eventos.hora-simulada=11",
        "gremtech.eventos.solo-horario-jornada=true"
})
class EventoHoraSimuladaTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PlanActivoStore planActivoStore;

    @Autowired
    private RestriccionRepository restriccionRepository;

    @Autowired
    private MotorClient motorClient;

    @Test
    void eventoNocturnoConHoraSimulada_seReescribeA11EntraAMotorYDisparaRestriccion() throws Exception {
        RestriccionEntity r = new RestriccionEntity();
        r.setId("RZ-TEST-SIM");
        r.setZona("Z-B");
        r.setDesde("11:00");
        r.setHasta("12:00");
        r.setRolesPermitidosJson("[\"operador_maquinaria\"]");
        r.setMotivo("Prueba hora simulada");
        r.setOrigen("test");
        r.setActiva(true);
        r.setCreadaEn(OffsetDateTime.parse("2026-12-21T08:00:00.000-03:00"));
        restriccionRepository.save(r);

        try {
            String payload = """
                    {
                      "tipo": "observacion",
                      "ts": "2026-12-21T23:45:12.345-03:00",
                      "camara": "cam-noche",
                      "fuente": "webcam",
                      "zona": "Z-B",
                      "fps": 12.0,
                      "personas": [
                        {
                          "track": 8801,
                          "trabajador": "W-001",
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
                            .content(payload))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.ok", is(true)))
                    .andExpect(jsonPath("$.hora", is(11)))
                    .andExpect(jsonPath("$.ts", is("2026-12-21T11:45:12.345-03:00")))
                    .andExpect(jsonPath("$.hora_simulada", is(true)))
                    .andExpect(jsonPath("$.ts_original", is("2026-12-21T23:45:12.345-03:00")))
                    .andExpect(jsonPath("$.alertas[*].codigo", hasItem("ZONA_RESTRINGIDA")));

            List<Map<String, Object>> observado = motorClient.construirObservado("2026-12-21");
            assertThat(observado).anyMatch(o ->
                    "Z-B".equals(o.get("zona")) && Integer.valueOf(11).equals(o.get("hora")));
        } finally {
            restriccionRepository.deleteById("RZ-TEST-SIM");
        }
    }

    @Test
    void eventoValidator_rechazaHoraSimuladaInvalida() {
        for (String invalida : List.of("7", "18", "23", "abc")) {
            assertThatThrownBy(() -> new EventoValidator(planActivoStore, false, invalida))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("8 y 17");
        }
    }
}
