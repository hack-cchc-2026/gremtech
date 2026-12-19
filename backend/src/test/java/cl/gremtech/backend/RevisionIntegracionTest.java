package cl.gremtech.backend;

import cl.gremtech.backend.config.DemoDataSeeder;
import cl.gremtech.backend.evento.ObservacionEntity;
import cl.gremtech.backend.evento.ObservacionRepository;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.recomendacion.RecomendacionService;
import cl.gremtech.backend.restriccion.RestriccionEntity;
import cl.gremtech.backend.restriccion.RestriccionRepository;
import cl.gremtech.backend.riesgo.MotorClient;
import cl.gremtech.backend.trabajador.TrabajadorEntity;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RevisionIntegracionTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObservacionRepository observacionRepository;

    @Autowired
    private MotorClient motorClient;

    @Autowired
    private TrabajadorRepository trabajadorRepository;

    @Autowired
    private RestriccionRepository restriccionRepository;

    @Autowired
    private PlanActivoStore planActivoStore;

    @Autowired
    private RecomendacionService recomendacionService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void construirObservado_conMasDe50Observaciones_retornaUltimaPorZonaYHora() {
        observacionRepository.deleteAll();
        LocalDate fecha = LocalDate.of(2026, 12, 20);

        // Observacion antigua en Z-A#9 que quedaria fuera con findTop50
        ObservacionEntity antiguaZA = crearObs("Z-A", fecha, 9,
                OffsetDateTime.parse("2026-12-20T09:01:00.000-03:00"), 4);
        observacionRepository.save(antiguaZA);

        // 60 observaciones mas recientes en Z-B#11
        for (int i = 1; i <= 60; i++) {
            OffsetDateTime ts = OffsetDateTime.parse("2026-12-20T11:00:00.000-03:00").plusSeconds(i);
            observacionRepository.save(crearObs("Z-B", fecha, 11, ts, i));
        }

        // Empate exacto de timestamp en Z-B#11 -> debe ganar la de id mayor (personas = 99)
        OffsetDateTime tsEmpate = OffsetDateTime.parse("2026-12-20T11:01:00.000-03:00");
        observacionRepository.save(crearObs("Z-B", fecha, 11, tsEmpate, 99));

        List<Map<String, Object>> observado = motorClient.construirObservado("2026-12-20");

        assertThat(observado).hasSize(2);
        Map<String, Object> filaZA = observado.stream()
                .filter(m -> "Z-A".equals(m.get("zona")) && Integer.valueOf(9).equals(m.get("hora")))
                .findFirst()
                .orElseThrow();
        Map<String, Object> filaZB = observado.stream()
                .filter(m -> "Z-B".equals(m.get("zona")) && Integer.valueOf(11).equals(m.get("hora")))
                .findFirst()
                .orElseThrow();

        assertThat(filaZA.get("personas")).isEqualTo(4);
        assertThat(filaZB.get("personas")).isEqualTo(99);
    }

    @Test
    void demoDataSeeder_sinFlagConsentimientosDemo_siembraSinConsentimiento() {
        long countOriginal = trabajadorRepository.count();
        trabajadorRepository.deleteAll();
        try {
            DemoDataSeeder seederSeguro = new DemoDataSeeder(planActivoStore, trabajadorRepository, false);
            seederSeguro.run();

            List<TrabajadorEntity> sembrados = trabajadorRepository.findAll();
            assertThat(sembrados).isNotEmpty();
            assertThat(sembrados).allSatisfy(t -> {
                assertThat(t.isConsentimiento()).isFalse();
                assertThat(t.getFirmadoPor()).isNull();
                assertThat(t.getFechaConsentimiento()).isNull();
            });
        } finally {
            trabajadorRepository.deleteAll();
            new DemoDataSeeder(planActivoStore, trabajadorRepository, true).run();
            assertThat(trabajadorRepository.count()).isEqualTo(countOriginal);
        }
    }

    @Test
    void eventoService_completaYCorrigeRolDesdeFichaTrabajador() throws Exception {
        // Restriccion en Z-D 15:00-17:00 solo para operador_maquinaria
        RestriccionEntity r = new RestriccionEntity();
        r.setId("RZ-TEST-ROL");
        r.setZona("Z-D");
        r.setDesde("15:00");
        r.setHasta("17:00");
        r.setRolesPermitidosJson("[\"operador_maquinaria\"]");
        r.setMotivo("Prueba rol ficha");
        r.setOrigen("test");
        r.setActiva(true);
        r.setCreadaEn(OffsetDateTime.parse("2026-12-19T08:00:00.000-03:00"));
        restriccionRepository.save(r);

        try {
            // 1. W-001 (constructor en ficha) enviado con rol null -> debe completarse y disparar ZONA_RESTRINGIDA
            String payloadRolNull = """
                    {
                      "tipo": "observacion",
                      "ts": "2026-12-19T15:30:00.000-03:00",
                      "camara": "cam-rol",
                      "fuente": "webcam",
                      "zona": "Z-D",
                      "fps": 15.0,
                      "personas": [
                        {
                          "track": 5001,
                          "trabajador": "W-001",
                          "rol": null,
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
                            .content(payloadRolNull))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.alertas[*].codigo", hasItem("ZONA_RESTRINGIDA")))
                    .andExpect(jsonPath("$.alertas[0].rol", is("constructor")));

            // 2. W-001 enviado con rol falso "operador_maquinaria" -> debe prevalecer la ficha ("constructor") y alertar
            String payloadRolSuplantado = """
                    {
                      "tipo": "observacion",
                      "ts": "2026-12-19T15:40:00.000-03:00",
                      "camara": "cam-rol",
                      "fuente": "webcam",
                      "zona": "Z-D",
                      "fps": 15.0,
                      "personas": [
                        {
                          "track": 5002,
                          "trabajador": "W-001",
                          "rol": "operador_maquinaria",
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
                            .content(payloadRolSuplantado))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.alertas[*].codigo", hasItem("ZONA_RESTRINGIDA")))
                    .andExpect(jsonPath("$.alertas[0].rol", is("constructor")));
        } finally {
            restriccionRepository.deleteById("RZ-TEST-ROL");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void recomendacionService_derivaInstruccionesSegunEscenario() throws Exception {
        String optJson = Files.readString(planActivoStore.getEjemplosDir().resolve("optimizar_respuesta.json"));
        Map<String, Object> optMap = objectMapper.readValue(optJson, new TypeReference<>() {});
        List<Map<String, Object>> escenarios = (List<Map<String, Object>>) optMap.get("escenarios");
        Map<String, Object> plan = planActivoStore.getPlan();

        Method derivar = RecomendacionService.class.getDeclaredMethod(
                "derivarInstruccionesDeEscenario",
                Map.class,
                Map.class
        );
        derivar.setAccessible(true);

        // E-00 (sin cambios) -> sin instrucciones
        Map<String, Object> e00 = buscarEscenario(escenarios, "E-00");
        List<Map<String, Object>> instE00 = (List<Map<String, Object>>) derivar.invoke(recomendacionService, e00, plan);
        assertThat(instE00).isEmpty();

        // E-01 (T-HORM-LOSA en Z-D a las 08:00, dur 4h) -> Z-D 08:00-12:00
        Map<String, Object> e01 = buscarEscenario(escenarios, "E-01");
        List<Map<String, Object>> instE01 = (List<Map<String, Object>>) derivar.invoke(recomendacionService, e01, plan);
        assertThat(instE01).hasSize(1);
        assertThat(instE01.getFirst().get("zona")).isEqualTo("Z-D");
        assertThat(instE01.getFirst().get("desde")).isEqualTo("08:00");
        assertThat(instE01.getFirst().get("hasta")).isEqualTo("12:00");

        // E-03 (T-DESC-FIERRO en Z-C a las 13:00, dur 1h) -> Z-C 13:00-14:00 (no Z-B hardcodeado)
        Map<String, Object> e03 = buscarEscenario(escenarios, "E-03");
        List<Map<String, Object>> instE03 = (List<Map<String, Object>>) derivar.invoke(recomendacionService, e03, plan);
        assertThat(instE03).hasSize(1);
        assertThat(instE03.getFirst().get("zona")).isEqualTo("Z-C");
        assertThat(instE03.getFirst().get("desde")).isEqualTo("13:00");
        assertThat(instE03.getFirst().get("hasta")).isEqualTo("14:00");
        assertThat((List<String>) instE03.getFirst().get("roles_permitidos"))
                .contains("operador_maquinaria", "prevencionista", "supervisor");

        // E-02 (3 cambios en Z-B) -> 3 instrucciones distintas en Z-B
        Map<String, Object> e02 = buscarEscenario(escenarios, "E-02");
        List<Map<String, Object>> instE02 = (List<Map<String, Object>>) derivar.invoke(recomendacionService, e02, plan);
        assertThat(instE02).hasSize(3);
        assertThat(instE02).allSatisfy(i -> assertThat(i.get("zona")).isEqualTo("Z-B"));

        // Cambio de zona sintetico (C-PEO de Z-C a Z-A)
        Map<String, Object> eZona = Map.of(
                "id", "E-Z",
                "cambios", List.of(Map.of(
                        "tipo", "cambiar_zona",
                        "cuadrilla", "C-PEO",
                        "de", "Z-C",
                        "a", "Z-A"
                ))
        );
        List<Map<String, Object>> instZona = (List<Map<String, Object>>) derivar.invoke(recomendacionService, eZona, plan);
        assertThat(instZona).hasSize(1);
        assertThat(instZona.getFirst().get("zona")).isEqualTo("Z-C");
        assertThat((String) instZona.getFirst().get("mensaje_voz")).contains("Zona C").contains("Zona A");
    }

    private Map<String, Object> buscarEscenario(List<Map<String, Object>> escenarios, String id) {
        return escenarios.stream()
                .filter(e -> id.equals(e.get("id")))
                .findFirst()
                .orElseThrow();
    }

    private ObservacionEntity crearObs(String zona, LocalDate fecha, int hora, OffsetDateTime ts, int personas) {
        ObservacionEntity e = new ObservacionEntity();
        e.setZona(zona);
        e.setFecha(fecha);
        e.setHora(hora);
        e.setTs(ts);
        e.setCamara("cam-qa");
        e.setFuente("webcam");
        e.setPersonasCount(personas);
        e.setPayloadJson("{\"peligros\":[]}");
        return e;
    }
}
