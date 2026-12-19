package cl.gremtech.backend;

import cl.gremtech.backend.agente.AgenteAreaService;
import cl.gremtech.backend.recomendacion.RecomendacionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Agente de área: decide cuándo pedir inspección y deja un borrador de recomendación tras el hallazgo. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AgenteAreaIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AgenteAreaService agente;

    @MockitoBean
    private RecomendacionService recomendacionService;

    @BeforeEach
    void limpiar() {
        agente.reiniciar();
    }

    private static String area(String camara, String zona, int personas, String maquinaria, boolean detalleSuficiente) {
        return """
                {"tipo":"area","ts":"2026-12-19T11:50:00.000-03:00","camara":"%s","fuente":"area","fps":9.5,
                 "zonas":[{"zona":"%s","personas":%d,"maquinaria":%s,"peligros":[],
                           "altura_persona_px":%s,"detalle_suficiente":%s}]}
                """.formatted(camara, zona, personas, maquinaria, detalleSuficiente ? "80" : "21", detalleSuficiente);
    }

    private void enviarArea(String empresa, String cuerpo) throws Exception {
        MvcResult r = mvc.perform(post("/api/eventos").header("X-Empresa", empresa)
                .contentType(MediaType.APPLICATION_JSON).content(cuerpo)).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
    }

    private List<JsonNode> conversacion(String empresa, String zona) throws Exception {
        String json = mvc.perform(get("/api/agentes/conversacion").header("X-Empresa", empresa)
                        .param("zona", zona).param("limit", "50"))
                .andReturn().getResponse().getContentAsString();
        List<JsonNode> lista = new ArrayList<>();
        objectMapper.readTree(json).forEach(lista::add);
        return lista;
    }

    private long antes(String empresa, String zona, String accion) throws Exception {
        return cuenta(conversacion(empresa, zona), accion);
    }

    private long cuenta(List<JsonNode> mensajes, String accion) {
        return mensajes.stream().filter(m -> accion.equals(m.path("accion").asString())).count();
    }

    private static final String PIDE = "pide_inspeccion";

    private String instruccionNueva(String empresa, String zona) throws Exception {
        return conversacion(empresa, zona).stream()
                .filter(x -> PIDE.equals(x.path("accion").asString()))
                .findFirst().orElseThrow().path("refs").path("instruccion_id").asString();
    }

    private int acusar(String empresa, String instruccionId, String cuerpo) throws Exception {
        return mvc.perform(post("/api/instrucciones/" + instruccionId + "/acuse").header("X-Empresa", empresa)
                .contentType(MediaType.APPLICATION_JSON).content(cuerpo)).andReturn().getResponse().getStatus();
    }

    @Test
    void sinDetalleDelEppPideInspeccionYQuedaEnLaConversacion() throws Exception {
        long antes = antes("EMP-01", "Z-C", PIDE);
        enviarArea("EMP-01", area("cam-area", "Z-C", 4, "{\"montacargas\":1}", false));

        List<JsonNode> msgs = conversacion("EMP-01", "Z-C");
        assertThat(cuenta(msgs, PIDE)).isEqualTo(antes + 1);
        JsonNode m = msgs.stream().filter(x -> PIDE.equals(x.path("accion").asString())).findFirst().orElseThrow();
        assertThat(m.path("de").asString()).isEqualTo("area");
        assertThat(m.path("para").asString()).isEqualTo("terreno");
        assertThat(m.path("modelo").asString()).isEqualTo("plantilla");
        assertThat(m.path("refs").path("instruccion_id").asString()).startsWith("I-");
        assertThat(m.path("texto").asString()).contains("Z-C");
    }

    @Test
    void noPideInspeccionSiHayDetalleYNadaPreocupante() throws Exception {
        long antes = antes("EMP-01", "Z-D", PIDE);
        enviarArea("EMP-01", area("cam-area", "Z-D", 2, "{}", true));
        assertThat(antes("EMP-01", "Z-D", PIDE)).isEqualTo(antes);
    }

    @Test
    void zonaSinPersonasNoPideInspeccionAunqueNoSeVeaElDetalle() throws Exception {
        long antes = antes("EMP-01", "Z-A", PIDE);
        enviarArea("EMP-01", area("cam-area", "Z-A", 0, "{}", false));
        assertThat(antes("EMP-01", "Z-A", PIDE)).isEqualTo(antes);
    }

    @Test
    void aglomeracionYMaquinariaConPersonasPidenInspeccion() throws Exception {
        long a = antes("EMP-01", "Z-A", PIDE);
        long b = antes("EMP-01", "Z-B", PIDE);
        enviarArea("EMP-01", area("cam-area", "Z-A", 6, "{}", true));
        enviarArea("EMP-01", area("cam-area", "Z-B", 2, "{\"grua\":1}", true));
        assertThat(antes("EMP-01", "Z-A", PIDE)).isEqualTo(a + 1);
        assertThat(antes("EMP-01", "Z-B", PIDE)).isEqualTo(b + 1);
    }

    @Test
    void noRepiteLaPeticionDentroDelEnfriamiento() throws Exception {
        long antes = antes("EMP-01", "Z-C", PIDE);
        String ev = area("cam-area", "Z-C", 4, "{}", false);
        enviarArea("EMP-01", ev);
        enviarArea("EMP-01", ev);
        enviarArea("EMP-01", ev);
        assertThat(antes("EMP-01", "Z-C", PIDE)).isEqualTo(antes + 1);
    }

    @Test
    void cadaEmpresaTieneSuPropioEnfriamientoYSuPropiaConversacion() throws Exception {
        long a1 = antes("EMP-01", "Z-C", PIDE);
        long a2 = antes("EMP-02", "Z-C", PIDE);
        enviarArea("EMP-01", area("cam-area", "Z-C", 4, "{}", false));
        enviarArea("EMP-02", area("cam-area-02", "Z-C", 4, "{}", false));
        assertThat(antes("EMP-01", "Z-C", PIDE)).isEqualTo(a1 + 1);
        assertThat(antes("EMP-02", "Z-C", PIDE)).isEqualTo(a2 + 1);
    }

    @Test
    void hallazgoDelTerrenoDejaUnBorradorDeRecomendacionUnaSolaVez() throws Exception {
        when(recomendacionService.crearRecomendacion(anyString(), anyString())).thenReturn(Map.of("id", "R-0001"));
        long antesRec = antes("EMP-01", "Z-C", "recomienda");
        enviarArea("EMP-01", area("cam-area", "Z-C", 4, "{}", false));
        String id = instruccionNueva("EMP-01", "Z-C");

        String acuse = "{\"estado\":\"cumplida\",\"camara\":\"cam-01\",\"hallazgos\":[\"A-0004\"]}";
        assertThat(acusar("EMP-01", id, acuse)).isEqualTo(200);
        assertThat(acusar("EMP-01", id, acuse)).isEqualTo(200);

        List<JsonNode> msgs = conversacion("EMP-01", "Z-C");
        assertThat(cuenta(msgs, "hallazgo")).isGreaterThanOrEqualTo(1);
        assertThat(cuenta(msgs, "recomienda")).isEqualTo(antesRec + 1);
        JsonNode rec = msgs.stream().filter(x -> "recomienda".equals(x.path("accion").asString())).findFirst().orElseThrow();
        assertThat(rec.path("refs").path("recomendacion_id").asString()).isEqualTo("R-0001");
        assertThat(rec.path("para").asString()).isEqualTo("persona");
        verify(recomendacionService).crearRecomendacion(eq("agente_area"), eq("A-0004"));
    }

    @Test
    void siElMotorFallaElAcuseIgualSeRegistra() throws Exception {
        when(recomendacionService.crearRecomendacion(anyString(), anyString()))
                .thenThrow(new cl.gremtech.backend.common.MotorNoDisponibleException("motor caído"));
        long antesRec = antes("EMP-01", "Z-C", "recomienda");
        enviarArea("EMP-01", area("cam-area", "Z-C", 4, "{}", false));
        String id = instruccionNueva("EMP-01", "Z-C");

        assertThat(acusar("EMP-01", id, "{\"estado\":\"cumplida\",\"camara\":\"cam-01\",\"hallazgos\":[\"A-0004\"]}")).isEqualTo(200);
        assertThat(antes("EMP-01", "Z-C", "recomienda")).isEqualTo(antesRec);
    }

    @Test
    void acuseSinHallazgosNoCreaRecomendacion() throws Exception {
        enviarArea("EMP-01", area("cam-area", "Z-C", 4, "{}", false));
        String id = instruccionNueva("EMP-01", "Z-C");
        acusar("EMP-01", id, "{\"estado\":\"cumplida\",\"camara\":\"cam-01\"}");
        verify(recomendacionService, never()).crearRecomendacion(anyString(), anyString());
    }
}
