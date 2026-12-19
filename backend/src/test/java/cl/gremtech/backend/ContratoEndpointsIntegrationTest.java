package cl.gremtech.backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ContratoEndpointsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void consentimientosVigentes_incluyeTrabajadoresSembrados() throws Exception {
        mockMvc.perform(get("/api/consentimientos/vigentes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ts").isString())
                .andExpect(jsonPath("$.codigos", hasItems(
                        "TRAB:W-001",
                        "TRAB:W-002",
                        "TRAB:W-003",
                        "TRAB:W-004",
                        "TRAB:W-005"
                )));
    }

    @Test
    void cicloCompletoTrabajadorConsentimientoYQr() throws Exception {
        // Rol invalido -> 400
        String trabajadorInvalido = """
                {
                  "id": "W-098",
                  "alias": "Rol Invalido",
                  "rol": "arquitecto",
                  "cuadrilla": "C-X"
                }
                """;
        mockMvc.perform(post("/api/trabajadores")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(trabajadorInvalido))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores[*].campo", hasItem("rol")));

        // Trabajador valido W-099 -> 201
        String trabajadorValido = """
                {
                  "id": "W-099",
                  "alias": "Supervisor QA",
                  "rol": "supervisor",
                  "cuadrilla": "C-SUP"
                }
                """;
        mockMvc.perform(post("/api/trabajadores")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(trabajadorValido))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", is("W-099")))
                .andExpect(jsonPath("$.rol", is("supervisor")));

        // Registrar consentimiento -> 200
        String consentimientoBody = """
                {
                  "firmado_por": "Supervisor QA",
                  "alcance": "Demo Hack CChC 2026",
                  "fecha": "2026-12-19"
                }
                """;
        mockMvc.perform(post("/api/trabajadores/W-099/consentimiento")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(consentimientoBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consentimiento", is(true)));

        // Obtener QR PNG -> 200 con firma PNG \x89PNG
        MvcResult qrResult = mockMvc.perform(get("/api/trabajadores/W-099/qr"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn();

        byte[] pngBytes = qrResult.getResponse().getContentAsByteArray();
        assertThat(pngBytes).hasSizeGreaterThan(100);
        assertThat(pngBytes[0]).isEqualTo((byte) 0x89);
        assertThat(pngBytes[1]).isEqualTo((byte) 0x50); // 'P'
        assertThat(pngBytes[2]).isEqualTo((byte) 0x4E); // 'N'
        assertThat(pngBytes[3]).isEqualTo((byte) 0x47); // 'G'

        // Revocar consentimiento -> 200
        mockMvc.perform(delete("/api/trabajadores/W-099/consentimiento"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consentimiento", is(false)));
    }

    @Test
    void cargarPlanDesdeExcelReal_retorna200Con4ZonasYSinErrores() throws Exception {
        byte[] xlsxBytes = Files.readAllBytes(Path.of("../docs/obra_ejemplo.xlsx"));
        MockMultipartFile archivo = new MockMultipartFile(
                "archivo",
                "obra_ejemplo.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                xlsxBytes
        );

        mockMvc.perform(multipart("/api/plan").file(archivo))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok", is(true)))
                .andExpect(jsonPath("$.errores", empty()))
                .andExpect(jsonPath("$.plan.zonas", hasSize(4)));
    }

    @Test
    void obtenerRiesgo_retornaCamposPrincipalesDelContrato() throws Exception {
        mockMvc.perform(get("/api/riesgo").param("fecha", "2026-12-19"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riesgo_jornada").exists())
                .andExpect(jsonPath("$.celdas").isArray())
                .andExpect(jsonPath("$.termino").exists())
                .andExpect(jsonPath("$.convergencia").exists());
    }

    @Test
    void flujoCompletoDosAgentes_recomendacionAprobacionRestriccionAcuseYAlertaZonaRestringida() throws Exception {
        // 1. Crear recomendacion por escalamiento
        String recReq = """
                {"origen":"escalamiento","alerta_id":"A-0001"}
                """;
        MvcResult recResult = mockMvc.perform(post("/api/recomendaciones")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(recReq))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", startsWith("R-")))
                .andExpect(jsonPath("$.estado", is("borrador")))
                .andExpect(jsonPath("$.origen", is("escalamiento")))
                .andExpect(jsonPath("$.alerta_id", is("A-0001")))
                .andExpect(jsonPath("$.instrucciones", not(empty())))
                .andReturn();

        JsonNode recJson = objectMapper.readTree(recResult.getResponse().getContentAsString());
        String recId = recJson.get("id").asText();
        String instId = recJson.get("instrucciones").get(0).get("id").asText();

        // 2. Consultar recomendacion por ID
        mockMvc.perform(get("/api/recomendaciones/" + recId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(recId)));

        // 3. Aprobar recomendacion
        String decisionReq = """
                {"decision":"aprobada","motivo":"OK","usuario":"jefe_obra"}
                """;
        mockMvc.perform(post("/api/recomendaciones/" + recId + "/decision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionReq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado", is("aprobada")))
                .andExpect(jsonPath("$.usuario_decision", is("jefe_obra")));

        // 4. Verificar restricciones vigentes con RZ-* para Z-C (derivada del escenario recomendado E-03: T-DESC-FIERRO 13:00-14:00)
        mockMvc.perform(get("/api/restricciones/vigentes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restricciones[*].id", hasItem(startsWith("RZ-"))))
                .andExpect(jsonPath("$.restricciones[*].zona", hasItem("Z-C")));

        // 5. Enviar acuse de instruccion
        String acuseReq = """
                {"estado":"recibida","camara":"cam-01","ts":"2026-12-19T11:47:31.200-03:00"}
                """;
        mockMvc.perform(post("/api/instrucciones/" + instId + "/acuse")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(acuseReq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(instId)))
                .andExpect(jsonPath("$.estado", is("recibida")))
                .andExpect(jsonPath("$.camara", is("cam-01")));

        // 6. Enviar observacion con un constructor en Z-C a las 13:30 -> dispara ZONA_RESTRINGIDA
        String eventoRestringido = """
                {
                  "tipo": "observacion",
                  "ts": "2026-12-19T13:30:00.000-03:00",
                  "camara": "cam-01",
                  "fuente": "webcam",
                  "zona": "Z-C",
                  "fps": 15.0,
                  "personas": [
                    {
                      "track": 77,
                      "trabajador": "W-001",
                      "rol": "constructor",
                      "consentimiento": true,
                      "casco": true,
                      "color_casco": "blanco",
                      "chaleco": true,
                      "cerca_de": []
                    }
                  ],
                  "peligros": []
                }
                """;
        MvcResult eventoResult = mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventoRestringido))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok", is(true)))
                .andExpect(jsonPath("$.alertas[*].codigo", hasItem("ZONA_RESTRINGIDA")))
                .andReturn();

        JsonNode eventoJson = objectMapper.readTree(eventoResult.getResponse().getContentAsString());
        String alertaId = null;
        for (JsonNode a : eventoJson.get("alertas")) {
            if ("ZONA_RESTRINGIDA".equals(a.get("codigo").asText())) {
                alertaId = a.get("id").asText();
                break;
            }
        }
        assertThat(alertaId).isNotNull().startsWith("A-");

        // 7. Marcar alerta como falso positivo
        mockMvc.perform(post("/api/alertas/" + alertaId + "/falso-positivo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Prueba QA\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(alertaId)))
                .andExpect(jsonPath("$.falso_positivo", is(true)))
                .andExpect(jsonPath("$.motivo_falso_positivo", is("Prueba QA")));

        // 8. Consultar recordatorios y reporte diario
        mockMvc.perform(get("/api/recordatorios"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ts").isString())
                .andExpect(jsonPath("$.zonas").isArray());

        mockMvc.perform(get("/api/reportes/diario"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ts").isString())
                .andExpect(jsonPath("$.total_observaciones").isNumber())
                .andExpect(jsonPath("$.total_alertas").isNumber())
                .andExpect(jsonPath("$.falsos_positivos").isNumber())
                .andExpect(jsonPath("$.restricciones_activas").isNumber());
    }
}
