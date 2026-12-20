package cl.gremtech.backend;

import cl.gremtech.backend.claude.ClaudeCliente;
import cl.gremtech.backend.claude.ClaudeProperties;
import cl.gremtech.backend.claude.RedactorClaude;
import cl.gremtech.backend.herramienta.HerramientasBackendService;
import cl.gremtech.backend.normativa.NormativaService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Normativa en el esquema común, texto de la recomendación (Claude o plantilla) y control del gasto. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NormativaYRedaccionTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private NormativaService normativa;

    @Autowired
    private HerramientasBackendService herramientas;

    @MockitoBean
    private RedactorClaude redactor;

    private JsonNode crearRecomendacion() throws Exception {
        String cuerpo = mvc.perform(post("/api/recomendaciones").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"origen\":\"boton\"}"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(cuerpo);
    }

    @Test
    void buscaElArticuloDeEppEnElEsquemaComun() {
        List<NormativaService.Norma> r = normativa.buscar("elementos de protección personal", 1);
        assertThat(r).hasSize(1);
        assertThat(r.getFirst().norma()).isEqualTo("DS 594");
        assertThat(r.getFirst().articulo()).isEqualTo("art. 53");
        assertThat(r.getFirst().cita()).containsKeys("fuente", "referencia", "fragmento");
    }

    @Test
    void unaConsultaSinPalabrasEnComunNoInventaNada() {
        assertThat(normativa.buscar("zzzz qqqq", 3)).isEmpty();
        assertThat(normativa.buscar("", 3)).isEmpty();
        assertThat(normativa.buscar(null, 3)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void laHerramientaBuscarNormativaDevuelveCitasYQuedaAuditada() {
        Map<String, Object> r = herramientas.buscarNormativa("deber de prevención de riesgos");
        List<Map<String, Object>> citas = (List<Map<String, Object>>) r.get("citas");
        assertThat(citas).isNotEmpty();
        assertThat(citas.getFirst().get("fuente")).isEqualTo("Ley 16.744");
        // En las pruebas no hay motor (puerto 19999): vuelve a la búsqueda por palabras.
        assertThat(r.get("origen")).isEqualTo("palabras");
    }

    @Test
    void sinClaudeLaRecomendacionDiceQueEsPlantillaYCitaLaNormaReal() throws Exception {
        when(redactor.disponible()).thenReturn(false);
        JsonNode r = crearRecomendacion();
        assertThat(r.path("modelo").asString()).isEqualTo("plantilla");
        assertThat(r.path("costo_usd").asDouble()).isZero();
        assertThat(r.path("explicacion").asString())
                .contains("simulación ilustrativa")
                .doesNotContain("Texto de ejemplo");
        assertThat(r.path("citas").size()).isGreaterThanOrEqualTo(1);
        assertThat(r.path("citas").toString()).doesNotContain("por completar");
    }

    @Test
    void conClaudeLaRecomendacionLlevaSuTextoSuModeloYSuCosto() throws Exception {
        when(redactor.disponible()).thenReturn(true);
        when(redactor.redactar(anyString(), anyString(), anyString(), anyLong()))
                .thenReturn(Optional.of(new RedactorClaude.Redaccion("Explicación escrita por Claude.", "claude-sonnet-5-5", 0.0042)));
        JsonNode r = crearRecomendacion();
        assertThat(r.path("explicacion").asString()).isEqualTo("Explicación escrita por Claude.");
        assertThat(r.path("modelo").asString()).isEqualTo("claude-sonnet-5-5");
        assertThat(r.path("costo_usd").asDouble()).isEqualTo(0.0042);
    }

    @Test
    void siClaudeNoRespondeLaRecomendacionIgualSale() throws Exception {
        when(redactor.disponible()).thenReturn(true);
        when(redactor.redactar(anyString(), anyString(), anyString(), anyLong())).thenReturn(Optional.empty());
        JsonNode r = crearRecomendacion();
        assertThat(r.path("modelo").asString()).isEqualTo("plantilla");
        assertThat(r.path("id").asString()).startsWith("R-");
    }

    @Test
    void descartaTextosConCifrasQueNoSalenDeLosDatos() {
        String datos = "<datos>reduccion_pct: 2.2 atraso_h: 0.0 hora 10:00</datos>";
        assertThat(RedactorClaude.numerosInventados("El riesgo baja 2,2% sin atraso (0.0 h) a las 10:00.", datos)).isEmpty();
        assertThat(RedactorClaude.numerosInventados("El riesgo baja 40% con 3 h de atraso.", datos))
                .containsExactlyInAnyOrder("40", "3");
    }

    @Test
    void bajoLaReservaDelPresupuestoSoloHayPlantilla() {
        ClaudeProperties p = new ClaudeProperties();
        p.setApiKey("clave-de-prueba");
        p.setPresupuestoUsd(5.0);
        p.setReservaUsd(1.0);
        ClaudeCliente c = new ClaudeCliente(p);
        assertThat(c.presupuestoPermite()).isTrue();
        c.registrarGasto(3.9);
        assertThat(c.presupuestoPermite()).isTrue();
        c.registrarGasto(0.2);
        assertThat(c.presupuestoPermite()).isFalse();
        assertThat(new RedactorClaude(c).disponible()).isFalse();
    }
}
