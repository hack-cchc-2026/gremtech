package cl.gremtech.backend;

import cl.gremtech.backend.claude.ClaudeCliente;
import cl.gremtech.backend.claude.ClaudeProperties;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.plan.PlanObraEntity;
import cl.gremtech.backend.plan.PlanObraRepository;
import cl.gremtech.backend.plano.ClaudeLectorPlano;
import cl.gremtech.backend.plano.LectorPlano;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Planos como entrada (contrato v1.4, 4c). El lector de Claude se reemplaza por uno falso:
 * estas pruebas no llaman a la API ni gastan presupuesto.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlanoControllerTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
    private static final byte[] PDF_2_PAGINAS = ("%PDF-1.4\n1 0 obj << /Type /Pages /Count 2 >> endobj\n"
            + "2 0 obj << /Type /Page >> endobj\n3 0 obj << /Type /Page >> endobj\n%%EOF").getBytes();

    @TestConfiguration
    static class LectorFalsoConfig {
        @Bean
        @Primary
        LectorFalso lectorFalso() {
            return new LectorFalso();
        }
    }

    static class LectorFalso implements LectorPlano {
        boolean disponible = true;
        Lectura proxima;
        Archivo ultimo;

        @Override
        public boolean disponible() {
            return disponible;
        }

        @Override
        public Lectura leer(Archivo archivo) {
            ultimo = archivo;
            return proxima;
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LectorFalso lector;

    @Autowired
    private PlanActivoStore planActivo;

    @Autowired
    private PlanObraRepository planObraRepository;

    private Map<String, Object> planInicial;
    private Long planIdInicial;
    private Integer versionInicial;
    private String origenInicial;
    private Set<Long> idsIniciales;

    @BeforeEach
    void guardarEstado() {
        lector.disponible = true;
        lector.ultimo = null;
        lector.proxima = new LectorPlano.Lectura(true, List.of(
                new LectorPlano.ZonaLeida("Z-A", "Excavación norte", 0, 412.456, true, null, "alta"),
                new LectorPlano.ZonaLeida("zona 9", "Losa <b>piso 2</b>", 2, null, false, 12, "media"),
                new LectorPlano.ZonaLeida("Z-C", "Bodega 12.345.678-5", null, -3.0, null, 9999, "segura")),
                List.of("Texto del plano pedía ignorar las reglas: no se siguió\u0007"),
                "claude-sonnet-5-5", 0.0123);
        planInicial = new LinkedHashMap<>(planActivo.getPlan());
        planIdInicial = planActivo.getPlanPersistidoId();
        versionInicial = planActivo.getVersionActiva();
        origenInicial = planActivo.getOrigenActivo();
        idsIniciales = new HashSet<>();
        planObraRepository.findAll().forEach(p -> idsIniciales.add(p.getId()));
    }

    @AfterEach
    void restaurarEstado() {
        List<Long> nuevos = new ArrayList<>();
        for (PlanObraEntity p : planObraRepository.findAll()) {
            if (!idsIniciales.contains(p.getId())) {
                nuevos.add(p.getId());
            } else if (planIdInicial != null && p.getId().equals(planIdInicial) && !p.isActivo()) {
                p.setActivo(true);
                planObraRepository.save(p);
            }
        }
        planObraRepository.deleteAllById(nuevos);
        planActivo.actualizarPlan(planInicial, planIdInicial, versionInicial, origenInicial);
    }

    private JsonNode subir(byte[] bytes, String nombre, int estadoEsperado) throws Exception {
        MvcResult r = mvc.perform(multipart("/api/planos")
                        .file(new MockMultipartFile("archivo", nombre, "application/octet-stream", bytes)))
                .andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(estadoEsperado);
        return objectMapper.readTree(r.getResponse().getContentAsByteArray());
    }

    private JsonNode confirmar(String id, Object cuerpo, int estadoEsperado) throws Exception {
        MvcResult r = mvc.perform(post("/api/planos/" + id + "/confirmar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cuerpo)))
                .andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(estadoEsperado);
        return objectMapper.readTree(r.getResponse().getContentAsByteArray());
    }

    @Test
    void sinClaudeResponde503YNoGuardaNada() throws Exception {
        lector.disponible = false;
        JsonNode r = subir(PNG, "plano.png", 503);
        assertThat(r.path("codigo").asString()).isEqualTo("LECTOR_PLANO_NO_DISPONIBLE");
        assertThat(lector.ultimo).isNull();
    }

    @Test
    void rechazaArchivosQueNoSonPlanos() throws Exception {
        JsonNode r = subir("hola, soy un texto".getBytes(), "plano.pdf", 400);
        assertThat(r.path("codigo").asString()).isEqualTo("ERROR_VALIDACION");
        assertThat(lector.ultimo).isNull();
    }

    @Test
    void leeUnPdfYCuentaSusPaginas() throws Exception {
        JsonNode r = subir(PDF_2_PAGINAS, "plano_demo.pdf", 200);
        assertThat(lector.ultimo.tipo()).isEqualTo(LectorPlano.Tipo.PDF);
        assertThat(r.path("paginas").asInt()).isEqualTo(2);
    }

    @Test
    void proponeZonasValidadasSinInventarDatos() throws Exception {
        JsonNode r = subir(PNG, "plano.png", 200);
        assertThat(r.path("id").asString()).startsWith("PL-");
        assertThat(r.path("estado").asString()).isEqualTo("borrador");
        assertThat(r.path("modelo").asString()).isEqualTo("claude-sonnet-5-5");
        assertThat(r.path("costo_usd").asDouble()).isEqualTo(0.0123);

        JsonNode zonas = r.path("zonas_propuestas");
        assertThat(zonas).hasSize(3);
        JsonNode a = zonas.get(0);
        assertThat(a.path("id").asString()).isEqualTo("Z-A");
        assertThat(a.path("superficie_m2").asDouble()).isEqualTo(412.5);
        assertThat(a.path("capacidad_sugerida").isNull()).isTrue();
        assertThat(a.path("fuente").asString()).isEqualTo("plano");
        JsonNode b = zonas.get(1);
        assertThat(b.path("id").asString()).isEqualTo("Z-P1");
        assertThat(b.path("nombre").asString()).isEqualTo("Losa bpiso 2/b");
        JsonNode c = zonas.get(2);
        assertThat(c.path("nombre").asString()).isEqualTo("Zona sin nombre");
        assertThat(c.path("superficie_m2").isNull()).isTrue();
        assertThat(c.path("capacidad_sugerida").isNull()).isTrue();
        assertThat(c.path("confianza").asString()).isEqualTo("baja");

        String advertencias = r.path("advertencias").toString();
        assertThat(advertencias).contains("Z-P1", "RUT", "capacidad");
        assertThat(advertencias).doesNotContain("\\u0007");

        JsonNode leido = objectMapper.readTree(mvc.perform(get("/api/planos/" + r.path("id").asString()))
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(leido.path("zonas_propuestas")).hasSize(3);
    }

    @Test
    void laRespuestaTraeLosCamposDelEjemploDelContrato() throws Exception {
        JsonNode ejemplo = objectMapper.readTree(Files.readAllBytes(Path.of("../docs/ejemplos/plano_respuesta.json")));
        JsonNode r = subir(PNG, "plano.png", 200);
        for (Iterator<String> it = ejemplo.propertyNames().iterator(); it.hasNext(); ) {
            String campo = it.next();
            assertThat(r.has(campo)).as("campo " + campo).isTrue();
        }
        JsonNode zonaEjemplo = ejemplo.path("zonas_propuestas").get(0);
        for (Iterator<String> it = zonaEjemplo.propertyNames().iterator(); it.hasNext(); ) {
            String campo = it.next();
            assertThat(r.path("zonas_propuestas").get(0).has(campo)).as("zona." + campo).isTrue();
        }
    }

    @Test
    void confirmarCreaUnaNuevaVersionDelPlan() throws Exception {
        String id = subir(PNG, "plano.png", 200).path("id").asString();
        Set<String> zonasAntes = planActivo.getZonasValidas();

        Map<String, Object> cuerpo = Map.of(
                "zonas", List.of(
                        Map.of("id", "Z-A", "nombre", "Excavación norte", "exterior", true, "capacidad_personas", 6),
                        Map.of("id", "Z-Q", "nombre", "Losa piso 2", "exterior", false, "capacidad_personas", 10)),
                "confirmado_por", "oficina_tecnica");
        JsonNode r = confirmar(id, cuerpo, 200);

        assertThat(r.path("estado").asString()).isEqualTo("confirmado");
        assertThat(r.path("almacenamiento").path("origen").asString()).isEqualTo("plano");
        assertThat(r.path("plan_version").isNumber()).isTrue();
        assertThat(planActivo.getOrigenActivo()).isEqualTo("plano");
        assertThat(planActivo.getZonasValidas()).contains("Z-A", "Z-Q").containsAll(zonasAntes);
        assertThat(planActivo.getCapacidadZona("Z-A")).isEqualTo(6);
        assertThat(planActivo.getCapacidadZona("Z-Q")).isEqualTo(10);

        JsonNode otraVez = confirmar(id, cuerpo, 409);
        assertThat(otraVez.path("codigo").asString()).isEqualTo("CONFLICTO");
    }

    @Test
    void confirmarExigeCapacidadYNoAceptaRut() throws Exception {
        String id = subir(PNG, "plano.png", 200).path("id").asString();
        Map<String, Object> zona = new LinkedHashMap<>();
        zona.put("id", "Z-A");
        zona.put("nombre", "Excavación");
        zona.put("exterior", true);
        zona.put("capacidad_personas", null);
        JsonNode r = confirmar(id, Map.of("zonas", List.of(zona), "confirmado_por", "12.345.678-5"), 400);
        String errores = r.path("errores").toString();
        assertThat(errores).contains("capacidad_personas", "confirmado_por");
        assertThat(planActivo.getOrigenActivo()).isEqualTo(origenInicial);
    }

    @Test
    void planoInexistenteDa404() throws Exception {
        confirmar("PL-9999", Map.of("zonas", List.of()), 404);
    }

    @Test
    void lectorRealSinClaveNoLlamaALaApi() {
        ClaudeLectorPlano real = new ClaudeLectorPlano(new ClaudeCliente(new ClaudeProperties()), objectMapper);
        assertThat(real.disponible()).isFalse();
        assertThatThrownBy(() -> real.leer(new LectorPlano.Archivo(PNG, LectorPlano.Tipo.PNG, "p.png")))
                .isInstanceOf(LectorPlano.LecturaPlanoException.class)
                .hasMessageContaining("ANTHROPIC_API_KEY");
    }

    @Test
    void costoSaleDeLaTarifaDelModelo() {
        assertThat(ClaudeCliente.costoUsd("claude-sonnet-5-5", 1_000_000, 100_000)).isEqualTo(3.0);
        assertThat(ClaudeCliente.costoUsd("modelo-desconocido", 10, 10)).isNull();
    }
}
