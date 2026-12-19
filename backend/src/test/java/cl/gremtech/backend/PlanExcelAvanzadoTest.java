package cl.gremtech.backend;

import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.plan.PlanObraEntity;
import cl.gremtech.backend.plan.PlanObraRepository;
import cl.gremtech.backend.trabajador.TrabajadorEntity;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.PaneInformation;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PlanExcelAvanzadoTest {

    private static final String XLSX_MEDIA_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final Path OBRA_EJEMPLO_PATH = Path.of("../docs/obra_ejemplo.xlsx");
    private static final Pattern XML_RGB_PATTERN = Pattern.compile("rgb=\"([0-9A-Fa-f]{6,8})\"");
    private static final Pattern XML_THEME_VAL_PATTERN = Pattern.compile("val=\"([0-9A-Fa-f]{6})\"");
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    private static final List<String> HOJAS_CANONICAS = List.of(
            "Obra", "Zonas", "Cuadrillas", "Maquinas", "Tareas", "Trabajadores", "Instrucciones"
    );

    private static final Map<String, List<String>> HEADERS_CANONICOS = createCanonicalHeaders();

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PlanActivoStore planActivoStore;

    @Autowired
    private PlanObraRepository planObraRepository;

    @Autowired
    private TrabajadorRepository trabajadorRepository;

    @Autowired
    private CacheManager cacheManager;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private Set<Long> initialPlanIds = Set.of();
    private Long initialActivePlanId;
    private Set<String> initialTrabajadorIds = Set.of();

    private static Map<String, List<String>> createCanonicalHeaders() {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put("Obra", List.of(
                "id", "nombre", "fecha", "inicio_jornada", "fin_jornada", "colacion_inicio", "colacion_fin"
        ));
        headers.put("Zonas", List.of("id", "nombre", "exterior", "capacidad_personas"));
        headers.put("Cuadrillas", List.of("id", "nombre", "personas", "especialidad", "hora_llegada"));
        headers.put("Maquinas", List.of("id", "tipo", "zona_base", "desde", "hasta", "carga_suspendida"));
        headers.put("Tareas", List.of(
                "id", "nombre", "zona", "cuadrilla", "maquina", "inicio_plan",
                "dur_min_h", "dur_probable_h", "dur_max_h", "altura", "sol",
                "material", "peso_kg", "depende_de", "fija"
        ));
        headers.put("Trabajadores", List.of(
                "id", "alias", "rol", "cuadrilla", "consentimiento", "fecha_consentimiento", "alias_alternativos"
        ));
        return Map.copyOf(headers);
    }

    @BeforeEach
    void captureInitialState() {
        Set<Long> planIds = new HashSet<>();
        Long activeId = null;
        for (PlanObraEntity entity : planObraRepository.findAll()) {
            planIds.add(entity.getId());
            if (entity.isActivo()) {
                activeId = entity.getId();
            }
        }
        this.initialPlanIds = planIds;
        this.initialActivePlanId = activeId;

        Set<String> workerIds = new HashSet<>();
        for (TrabajadorEntity entity : trabajadorRepository.findAll()) {
            workerIds.add(entity.getId());
        }
        this.initialTrabajadorIds = workerIds;
    }

    @AfterEach
    void restoreGlobalState() {
        List<Long> addedPlanIds = new ArrayList<>();
        List<PlanObraEntity> existingChanged = new ArrayList<>();
        for (PlanObraEntity entity : planObraRepository.findAll()) {
            if (!initialPlanIds.contains(entity.getId())) {
                addedPlanIds.add(entity.getId());
            } else {
                boolean shouldBeActive = initialActivePlanId != null && initialActivePlanId.equals(entity.getId());
                if (entity.isActivo() != shouldBeActive) {
                    entity.setActivo(shouldBeActive);
                    existingChanged.add(entity);
                }
            }
        }
        if (!addedPlanIds.isEmpty()) {
            planObraRepository.deleteAllById(addedPlanIds);
        }
        if (!existingChanged.isEmpty()) {
            planObraRepository.saveAll(existingChanged);
        }

        List<String> addedWorkerIds = new ArrayList<>();
        for (TrabajadorEntity worker : trabajadorRepository.findAll()) {
            if (!initialTrabajadorIds.contains(worker.getId())) {
                addedWorkerIds.add(worker.getId());
            }
        }
        if (!addedWorkerIds.isEmpty()) {
            trabajadorRepository.deleteAllById(addedWorkerIds);
        }

        if (initialActivePlanId != null) {
            if (!planActivoStore.restaurarDesdeBdSiExiste()) {
                planActivoStore.cargarPlanDesdeDisco();
            }
        } else {
            planActivoStore.cargarPlanDesdeDisco();
        }
    }

    @Test
    void auditoriaSinAzulEnPlantillasExportYDisco() throws Exception {
        HttpResponse<byte[]> ejemploResp = httpGetBytes("/api/plan/plantilla?con_ejemplo=true");
        assertThat(ejemploResp.statusCode()).isEqualTo(200);
        assertThat(ejemploResp.headers().firstValue("X-Plantilla-Modo").orElse("")).isEqualTo("ejemplo");
        assertThat(ejemploResp.headers().firstValue("X-Plantilla-Sin-Azul").orElse("")).isEqualTo("true");
        assertZeroBlue(ejemploResp.body(), "plantilla?con_ejemplo=true");

        HttpResponse<byte[]> vaciaResp = httpGetBytes("/api/plan/plantilla?con_ejemplo=false");
        assertThat(vaciaResp.statusCode()).isEqualTo(200);
        assertThat(vaciaResp.headers().firstValue("X-Plantilla-Modo").orElse("")).isEqualTo("vacia");
        assertThat(vaciaResp.headers().firstValue("X-Plantilla-Sin-Azul").orElse("")).isEqualTo("true");
        assertZeroBlue(vaciaResp.body(), "plantilla?con_ejemplo=false");

        HttpResponse<byte[]> exportResp = httpGetBytes("/api/plan/exportar");
        assertThat(exportResp.statusCode()).isEqualTo(200);
        assertThat(exportResp.headers().firstValue("X-Plantilla-Modo").orElse("")).isEqualTo("plan_activo");
        assertThat(exportResp.headers().firstValue("X-Plantilla-Sin-Azul").orElse("")).isEqualTo("true");
        assertZeroBlue(exportResp.body(), "exportar");

        byte[] diskBytes = Files.readAllBytes(OBRA_EJEMPLO_PATH);
        assertZeroBlue(diskBytes, "docs/obra_ejemplo.xlsx");
    }

    @Test
    void estructuraPlantillaEsquemaYCacheCaffeine() throws Exception {
        assertThat(cacheManager).isInstanceOf(CaffeineCacheManager.class);
        assertThat(cacheManager.getCacheNames()).contains("planPlantillaVacia");

        Cache rawCache = cacheManager.getCache("planPlantillaVacia");
        assertThat(rawCache).isInstanceOf(CaffeineCache.class);
        CaffeineCache caffeineCache = (CaffeineCache) rawCache;
        CacheStats statsAntes = caffeineCache.getNativeCache().stats();

        HttpResponse<byte[]> vacia1 = httpGetBytes("/api/plan/plantilla?con_ejemplo=false");
        HttpResponse<byte[]> vacia2 = httpGetBytes("/api/plan/plantilla?con_ejemplo=false");
        assertThat(vacia1.statusCode()).isEqualTo(200);
        assertThat(vacia2.statusCode()).isEqualTo(200);
        assertThat(vacia2.body()).isEqualTo(vacia1.body());

        CacheStats statsDespues = caffeineCache.getNativeCache().stats();
        assertThat(statsDespues.hitCount()).isGreaterThan(statsAntes.hitCount());

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(vacia1.body()))) {
            List<String> sheetNames = new ArrayList<>();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                sheetNames.add(wb.getSheetName(i));
            }
            assertThat(sheetNames).containsExactlyElementsOf(HOJAS_CANONICAS);

            for (Map.Entry<String, List<String>> entry : HEADERS_CANONICOS.entrySet()) {
                XSSFSheet sheet = wb.getSheet(entry.getKey());
                assertThat(sheet).as("hoja=%s", entry.getKey()).isNotNull();

                Row headerRow = sheet.getRow(0);
                assertThat(headerRow).as("fila 0 de %s", entry.getKey()).isNotNull();
                List<String> actualHeaders = new ArrayList<>();
                for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                    actualHeaders.add(headerRow.getCell(c).getStringCellValue());
                }
                assertThat(actualHeaders)
                        .as("encabezados canonicos de %s", entry.getKey())
                        .containsExactlyElementsOf(entry.getValue());

                PaneInformation pane = sheet.getPaneInformation();
                assertThat(pane).as("pane de %s", entry.getKey()).isNotNull();
                assertThat(pane.isFreezePane()).as("freezePane en %s", entry.getKey()).isTrue();
                assertThat(pane.getVerticalSplitPosition()).as("col split en %s", entry.getKey()).isEqualTo((short) 0);
                assertThat(pane.getHorizontalSplitPosition()).as("row split en %s", entry.getKey()).isEqualTo((short) 1);

                assertThat(sheet.getCTWorksheet().isSetAutoFilter())
                        .as("autoFilter en %s", entry.getKey())
                        .isTrue();
            }

            Map<String, Integer> expectedValidations = Map.of(
                    "Zonas", 1,
                    "Maquinas", 2,
                    "Tareas", 6,
                    "Trabajadores", 3
            );
            for (Map.Entry<String, Integer> entry : expectedValidations.entrySet()) {
                List<? extends DataValidation> validations = wb.getSheet(entry.getKey()).getDataValidations();
                assertThat(validations)
                        .as("DataValidation desplegables en %s", entry.getKey())
                        .hasSize(entry.getValue());
            }
        }

        HttpResponse<String> esquemaResp = httpGet("/api/plan/esquema");
        assertThat(esquemaResp.statusCode()).isEqualTo(200);
        JsonNode esquema = objectMapper.readTree(esquemaResp.body());
        assertThat(esquema.path("paleta_sin_azul").asBoolean(false)).isTrue();
        assertThat(esquema.path("hojas")).hasSize(6);

        List<String> rolesEsquema = extractRolesFromEsquema(esquema);
        assertThat(rolesEsquema).containsExactlyInAnyOrder(
                "constructor", "soldador", "operador_maquinaria", "ingeniero", "prevencionista", "supervisor"
        );
    }

    @Test
    void roundTripCompletoPlantillaCargarExportarYValidar() throws Exception {
        HttpResponse<byte[]> plantillaResp = httpGetBytes("/api/plan/plantilla?con_ejemplo=true");
        assertThat(plantillaResp.statusCode()).isEqualTo(200);

        HttpResponse<String> cargaResp = httpPostMultipartXlsx(
                "/api/plan", "archivo", "plantilla_ejemplo.xlsx", plantillaResp.body()
        );
        assertThat(cargaResp.statusCode()).isEqualTo(200);
        JsonNode cargaJson = objectMapper.readTree(cargaResp.body());
        assertThat(cargaJson.path("ok").asBoolean(false)).isTrue();
        assertThat(cargaJson.path("errores")).isEmpty();

        JsonNode tareas = cargaJson.path("plan").path("tareas");
        assertThat(tareas.isArray()).isTrue();
        assertThat(tareas.size()).isGreaterThan(0);
        for (JsonNode tarea : tareas) {
            assertThat(tarea.has("material")).isTrue();
            assertThat(tarea.path("material").isNull()).isFalse();
            assertThat(tarea.path("material").isString()).isTrue();
        }

        HttpResponse<byte[]> exportResp = httpGetBytes("/api/plan/exportar");
        assertThat(exportResp.statusCode()).isEqualTo(200);

        HttpResponse<String> validarResp = httpPostMultipartXlsx(
                "/api/plan/validar", "archivo", "exportado.xlsx", exportResp.body()
        );
        assertThat(validarResp.statusCode()).isEqualTo(200);
        JsonNode validarJson = objectMapper.readTree(validarResp.body());
        assertThat(validarJson.path("ok").asBoolean(false)).isTrue();
        assertThat(validarJson.path("guardado").asBoolean(true)).isFalse();
        assertThat(validarJson.path("errores")).isEmpty();
        for (JsonNode tarea : validarJson.path("plan").path("tareas")) {
            assertThat(tarea.path("material").isNull()).isFalse();
        }
    }

    @Test
    void validacionesArchivoHojaYColumnas() throws Exception {
        // Archivo faltante
        HttpResponse<String> faltanteResp = httpPostEmptyMultipart("/api/plan");
        assertThat(faltanteResp.statusCode()).isEqualTo(400);
        JsonNode faltanteJson = objectMapper.readTree(faltanteResp.body());
        assertThat(faltanteJson.path("ok").asBoolean(true)).isFalse();
        assertHasIssueCode(faltanteJson.path("errores_detalle"), "ARCHIVO_FALTANTE");

        // Archivo corrupto no-OOXML
        HttpResponse<String> corruptoResp = httpPostMultipartXlsx(
                "/api/plan", "archivo", "corrupto.xlsx", "esto no es un archivo zip ni xlsx".getBytes(StandardCharsets.UTF_8)
        );
        assertThat(corruptoResp.statusCode()).isEqualTo(400);
        assertHasIssueCode(objectMapper.readTree(corruptoResp.body()).path("errores_detalle"), "ARCHIVO_INVALIDO");

        // Hoja faltante (Maquinas)
        byte[] sinMaquinas = buildPlanExcel(PlanData.minimal("OBRA-ERR-1", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            int idx = wb.getSheetIndex("Maquinas");
            wb.removeSheetAt(idx);
        });
        HttpResponse<String> hojaResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "sin_maquinas.xlsx", sinMaquinas);
        assertThat(hojaResp.statusCode()).isEqualTo(400);
        assertHasIssueCode(objectMapper.readTree(hojaResp.body()).path("errores_detalle"), "HOJA_FALTANTE");

        // Columna obligatoria faltante (Zonas.capacidad_personas)
        byte[] sinColumna = buildPlanExcel(PlanData.minimal("OBRA-ERR-2", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Sheet zonas = wb.getSheet("Zonas");
            Row header = zonas.getRow(0);
            header.getCell(3).setCellValue("otra_columna");
        });
        HttpResponse<String> colResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "sin_col.xlsx", sinColumna);
        assertThat(colResp.statusCode()).isEqualTo(400);
        assertHasIssueCode(objectMapper.readTree(colResp.body()).path("errores_detalle"), "COLUMNA_FALTANTE");
    }

    @Test
    void validacionesObligatoriosVaciosYHojasVacias() throws Exception {
        byte[] camposVacios = buildPlanExcel(PlanData.minimal("OBRA-ERR-3", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            wb.getSheet("Obra").getRow(1).getCell(2).setBlank();           // obra.fecha
            wb.getSheet("Zonas").getRow(1).getCell(1).setBlank();          // zonas.nombre
            wb.getSheet("Cuadrillas").getRow(1).getCell(2).setCellValue(0); // cuadrillas.personas = 0
            wb.getSheet("Cuadrillas").getRow(1).getCell(3).setBlank();     // cuadrillas.especialidad
            wb.getSheet("Maquinas").getRow(1).getCell(1).setBlank();       // maquinas.tipo
            wb.getSheet("Tareas").getRow(1).getCell(1).setBlank();         // tareas.nombre
            wb.getSheet("Trabajadores").getRow(1).getCell(1).setBlank();   // trabajadores.alias
        });

        HttpResponse<String> resp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "vacios.xlsx", camposVacios);
        assertThat(resp.statusCode()).isEqualTo(400);
        JsonNode json = objectMapper.readTree(resp.body());
        JsonNode detalle = json.path("errores_detalle");
        assertHasIssue(detalle, "Obra", "fecha", "CAMPO_OBLIGATORIO");
        assertHasIssue(detalle, "Zonas", "nombre", "CAMPO_OBLIGATORIO");
        assertHasIssue(detalle, "Cuadrillas", "personas", "VALOR_FUERA_DE_RANGO");
        assertHasIssue(detalle, "Cuadrillas", "especialidad", "CAMPO_OBLIGATORIO");
        assertHasIssue(detalle, "Maquinas", "tipo", "CAMPO_OBLIGATORIO");
        assertHasIssue(detalle, "Tareas", "nombre", "CAMPO_OBLIGATORIO");
        assertHasIssue(detalle, "Trabajadores", "alias", "CAMPO_OBLIGATORIO");

        // Cuadrillas vacia -> HOJA_VACIA
        byte[] cuadrillasVacia = buildPlanExcel(PlanData.minimal("OBRA-ERR-4", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Sheet s = wb.getSheet("Cuadrillas");
            s.removeRow(s.getRow(1));
        });
        HttpResponse<String> cuadResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "cuad_vacia.xlsx", cuadrillasVacia);
        assertThat(cuadResp.statusCode()).isEqualTo(400);
        assertHasIssue(objectMapper.readTree(cuadResp.body()).path("errores_detalle"), "Cuadrillas", null, "HOJA_VACIA");

        // Tareas vacia -> HOJA_VACIA
        byte[] tareasVacia = buildPlanExcel(PlanData.minimal("OBRA-ERR-5", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Sheet s = wb.getSheet("Tareas");
            s.removeRow(s.getRow(1));
        });
        HttpResponse<String> tareasResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "tareas_vacia.xlsx", tareasVacia);
        assertThat(tareasResp.statusCode()).isEqualTo(400);
        assertHasIssue(objectMapper.readTree(tareasResp.body()).path("errores_detalle"), "Tareas", null, "HOJA_VACIA");
    }

    @Test
    void validacionesHorariosJornadaMaquinasDuplicadosCiclosYDuraciones() throws Exception {
        // Horas invalidas ("25:00", "abc")
        byte[] horasInvalidas = buildPlanExcel(PlanData.minimal("OBRA-ERR-6", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            wb.getSheet("Cuadrillas").getRow(1).getCell(4).setCellValue("25:00");
            wb.getSheet("Tareas").getRow(1).getCell(5).setCellValue("abc");
        });
        HttpResponse<String> horasResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "horas.xlsx", horasInvalidas);
        assertThat(horasResp.statusCode()).isEqualTo(400);
        JsonNode horasDetalle = objectMapper.readTree(horasResp.body()).path("errores_detalle");
        assertHasIssue(horasDetalle, "Cuadrillas", "hora_llegada", "HORA_INVALIDA");
        assertHasIssue(horasDetalle, "Tareas", "inicio_plan", "HORA_INVALIDA");

        // Jornada invalida (inicio >= fin y colacion fuera de jornada)
        byte[] jornadaInvalida = buildPlanExcel(PlanData.minimal("OBRA-ERR-7", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Row obra = wb.getSheet("Obra").getRow(1);
            obra.getCell(3).setCellValue("18:00");
            obra.getCell(4).setCellValue("08:00");
        });
        HttpResponse<String> jornResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "jornada.xlsx", jornadaInvalida);
        assertThat(jornResp.statusCode()).isEqualTo(400);
        assertHasIssue(objectMapper.readTree(jornResp.body()).path("errores_detalle"), "Obra", "fin_jornada", "JORNADA_INVALIDA");

        byte[] colacionFuera = buildPlanExcel(PlanData.minimal("OBRA-ERR-8", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Row obra = wb.getSheet("Obra").getRow(1);
            obra.getCell(5).setCellValue("07:00");
            obra.getCell(6).setCellValue("07:45");
        });
        HttpResponse<String> colFueraResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "colacion.xlsx", colacionFuera);
        assertThat(colFueraResp.statusCode()).isEqualTo(400);
        assertHasIssue(objectMapper.readTree(colFueraResp.body()).path("errores_detalle"), "Obra", "colacion_inicio", "JORNADA_INVALIDA");

        // Maquina desde >= hasta y zona_base inexistente
        byte[] maquinaInvalida = buildPlanExcel(PlanData.minimal("OBRA-ERR-9", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Row maq = wb.getSheet("Maquinas").getRow(1);
            maq.getCell(2).setCellValue("Z-NO-EXISTE");
            maq.getCell(3).setCellValue("15:00");
            maq.getCell(4).setCellValue("12:00");
        });
        HttpResponse<String> maqResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "maquina.xlsx", maquinaInvalida);
        assertThat(maqResp.statusCode()).isEqualTo(400);
        JsonNode maqDetalle = objectMapper.readTree(maqResp.body()).path("errores_detalle");
        assertHasIssue(maqDetalle, "Maquinas", "hasta", "VENTANA_HORARIA_INVALIDA");
        assertHasIssue(maqDetalle, "Maquinas", "zona_base", "REFERENCIA_INVALIDA");

        // IDs duplicados en Zonas, Cuadrillas, Maquinas, Tareas y Trabajadores
        byte[] duplicados = buildPlanExcel(PlanData.minimal("OBRA-ERR-10", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            appendRow(wb.getSheet("Zonas"), "Z-1", "Zona Dup", "sí", 4);
            appendRow(wb.getSheet("Cuadrillas"), "C-1", "Cuad Dup", 3, "moldaje", "08:00");
            appendRow(wb.getSheet("Maquinas"), "M-1", "grua_torre", "Z-1", "08:00", "17:00", "sí");
            appendRow(wb.getSheet("Tareas"), "T-1", "Tarea Dup", "Z-1", "C-1", "", "10:00", 1, 2, 3, "no", "no", "fierro", 0, "", "no");
            appendRow(wb.getSheet("Trabajadores"), "W-901", "Trabajador Dup 901", "constructor", "C-1", "no", "", "");
        });
        HttpResponse<String> dupResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "duplicados.xlsx", duplicados);
        assertThat(dupResp.statusCode()).isEqualTo(400);
        JsonNode dupDetalle = objectMapper.readTree(dupResp.body()).path("errores_detalle");
        for (String hoja : List.of("Zonas", "Cuadrillas", "Maquinas", "Tareas", "Trabajadores")) {
            assertHasIssue(dupDetalle, hoja, "id", "ID_DUPLICADO");
        }

        // Dependencia circular T-1 -> T-2 -> T-1
        byte[] ciclo = buildPlanExcel(PlanData.minimal("OBRA-ERR-11", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Sheet tareas = wb.getSheet("Tareas");
            tareas.getRow(1).getCell(13).setCellValue("T-2");
            appendRow(tareas, "T-2", "Tarea Dos", "Z-1", "C-1", "", "10:00", 1, 2, 3, "no", "no", "fierro", 0, "T-1", "no");
        });
        HttpResponse<String> cicloResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "ciclo.xlsx", ciclo);
        assertThat(cicloResp.statusCode()).isEqualTo(400);
        JsonNode cicloDetalle = objectMapper.readTree(cicloResp.body()).path("errores_detalle");
        JsonNode cicloIssue = findIssueByCode(cicloDetalle, "DEPENDENCIA_CIRCULAR");
        assertThat(cicloIssue).isNotNull();
        assertThat(cicloIssue.path("valor").asString()).contains("->").contains("T-1").contains("T-2");

        // Auto-dependencia T-1 -> T-1
        byte[] autoCiclo = buildPlanExcel(PlanData.minimal("OBRA-ERR-12", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            wb.getSheet("Tareas").getRow(1).getCell(13).setCellValue("T-1");
        });
        HttpResponse<String> autoCicloResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "autociclo.xlsx", autoCiclo);
        assertThat(autoCicloResp.statusCode()).isEqualTo(400);
        JsonNode autoCicloIssue = findIssueByCode(
                objectMapper.readTree(autoCicloResp.body()).path("errores_detalle"), "DEPENDENCIA_CIRCULAR"
        );
        assertThat(autoCicloIssue).isNotNull();
        assertThat(autoCicloIssue.path("valor").asString()).isEqualTo("T-1 -> T-1");

        // Duraciones invalidas (dur_min_h <= 0 y dur_min_h > dur_probable_h) y peso_kg < 0
        byte[] durNeg = buildPlanExcel(PlanData.minimal("OBRA-ERR-13", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Row t = wb.getSheet("Tareas").getRow(1);
            t.getCell(6).setCellValue(0);
            t.getCell(12).setCellValue(-50);
        });
        HttpResponse<String> durNegResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "dur_neg.xlsx", durNeg);
        assertThat(durNegResp.statusCode()).isEqualTo(400);
        JsonNode durNegDetalle = objectMapper.readTree(durNegResp.body()).path("errores_detalle");
        assertHasIssue(durNegDetalle, "Tareas", "dur_min_h", "VALOR_FUERA_DE_RANGO");
        assertHasIssue(durNegDetalle, "Tareas", "peso_kg", "VALOR_FUERA_DE_RANGO");

        byte[] durDesordenada = buildPlanExcel(PlanData.minimal("OBRA-ERR-14", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Row t = wb.getSheet("Tareas").getRow(1);
            t.getCell(6).setCellValue(4);
            t.getCell(7).setCellValue(2);
            t.getCell(8).setCellValue(5);
        });
        HttpResponse<String> durDesResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "dur_desord.xlsx", durDesordenada);
        assertThat(durDesResp.statusCode()).isEqualTo(400);
        assertHasIssue(objectMapper.readTree(durDesResp.body()).path("errores_detalle"), "Tareas", "dur_probable_h", "DURACION_INVALIDA");
    }

    @Test
    void validacionesTrabajadoresLey19628YTiposNativosExcel() throws Exception {
        byte[] trabajadoresMalos = buildPlanExcel(PlanData.minimal("OBRA-ERR-15", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            Sheet w = wb.getSheet("Trabajadores");
            // Fila 2 (existente W-901): ID invalido, rol invalido, cuadrilla inexistente
            Row r1 = w.getRow(1);
            r1.getCell(0).setCellValue("ABC");
            r1.getCell(1).setCellValue("Alias Base 901");
            r1.getCell(2).setCellValue("gerente");
            r1.getCell(3).setCellValue("C-NO-EXISTE");
            // Alias duplicado
            appendRow(w, "W-902", "Alias Base 901", "constructor", "C-1", "no", "", "");
            // RUT embebido en alias (Ley 19.628)
            appendRow(w, "W-903", "Operador 12.345.678-5", "soldador", "C-1", "no", "", "");
            // alias_alternativos con colision y RUT embebido
            appendRow(w, "W-904", "Alias Cuatro 904", "constructor", "C-1", "no", "", "Alias Base 901; Op 12.345.678-5");
        });
        HttpResponse<String> trabResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "trab_malos.xlsx", trabajadoresMalos);
        assertThat(trabResp.statusCode()).isEqualTo(400);
        JsonNode trabDetalle = objectMapper.readTree(trabResp.body()).path("errores_detalle");
        assertHasIssue(trabDetalle, "Trabajadores", "id", "ID_TRABAJADOR_INVALIDO");
        assertHasIssue(trabDetalle, "Trabajadores", "rol", "ROL_INVALIDO");
        assertHasIssue(trabDetalle, "Trabajadores", "cuadrilla", "REFERENCIA_INVALIDA");
        assertHasIssue(trabDetalle, "Trabajadores", "alias", "ALIAS_DUPLICADO");
        assertHasIssue(trabDetalle, "Trabajadores", "alias", "RUT_NO_PERMITIDO");
        assertHasIssue(trabDetalle, "Trabajadores", "alias_alternativos", "ALIAS_DUPLICADO");
        assertHasIssue(trabDetalle, "Trabajadores", "alias_alternativos", "RUT_NO_PERMITIDO");

        // Celdas nativas numericas de fecha (Excel date serial) y hora (0.375 -> 09:00)
        LocalDate fechaSerial = LocalDate.of(2026, 12, 20);
        byte[] nativos = buildPlanExcel(PlanData.minimal("OBRA-NATIVO", "Z-1", "C-1", "M-1", "T-1", "W-905"), wb -> {
            DataFormat df = wb.createDataFormat();
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(df.getFormat("yyyy-mm-dd"));
            CellStyle timeStyle = wb.createCellStyle();
            timeStyle.setDataFormat(df.getFormat("hh:mm"));

            Cell fechaCell = wb.getSheet("Obra").getRow(1).getCell(2);
            fechaCell.setCellValue(DateUtil.getExcelDate(fechaSerial));
            fechaCell.setCellStyle(dateStyle);

            Cell inicioPlanCell = wb.getSheet("Tareas").getRow(1).getCell(5);
            inicioPlanCell.setCellValue(0.375); // 09:00
            inicioPlanCell.setCellStyle(timeStyle);

            Cell llegadaCell = wb.getSheet("Cuadrillas").getRow(1).getCell(4);
            llegadaCell.setCellValue(0.3333333333333333); // 08:00
            llegadaCell.setCellStyle(timeStyle);
        });
        HttpResponse<String> natResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "nativos.xlsx", nativos);
        assertThat(natResp.statusCode()).isEqualTo(200);
        JsonNode natJson = objectMapper.readTree(natResp.body());
        assertThat(natJson.path("ok").asBoolean(false)).isTrue();
        assertThat(natJson.path("plan").path("obra").path("fecha").asString()).isEqualTo("2026-12-20");
        assertThat(natJson.path("plan").path("tareas").get(0).path("inicio_plan").asString()).isEqualTo("09:00");
        assertThat(natJson.path("plan").path("cuadrillas").get(0).path("hora_llegada").asString()).isEqualTo("08:00");
    }

    @Test
    void erroresEstructuradosAdvertenciasYEstricto() throws Exception {
        // Estructura errores_detalle[] y errores_por_hoja{}
        byte[] conError = buildPlanExcel(PlanData.minimal("OBRA-ESTRUCT", "Z-1", "C-1", "M-1", "T-1", "W-901"), wb -> {
            wb.getSheet("Tareas").getRow(1).getCell(5).setCellValue("26:00");
        });
        HttpResponse<String> errResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "estruct.xlsx", conError);
        assertThat(errResp.statusCode()).isEqualTo(400);
        JsonNode errJson = objectMapper.readTree(errResp.body());
        JsonNode issue = errJson.path("errores_detalle").get(0);
        for (String campo : List.of("hoja", "fila", "columna", "codigo", "severidad", "mensaje")) {
            assertThat(issue.has(campo)).as("campo %s en errores_detalle", campo).isTrue();
        }
        assertThat(errJson.path("errores_por_hoja").has("Tareas")).isTrue();
        assertThat(errJson.path("errores_por_hoja").path("Tareas").isArray()).isTrue();
        assertThat(errJson.path("errores_por_hoja").path("Tareas").size()).isGreaterThanOrEqualTo(1);

        // docs/obra_ejemplo.xlsx sin estricto -> 200 OK con advertencia TAREA_EN_COLACION (T-HORM-LOSA, 13:00)
        byte[] obraEjemploBytes = Files.readAllBytes(OBRA_EJEMPLO_PATH);
        HttpResponse<String> normalResp = httpPostMultipartXlsx("/api/plan", "archivo", "obra_ejemplo.xlsx", obraEjemploBytes);
        assertThat(normalResp.statusCode()).isEqualTo(200);
        JsonNode normalJson = objectMapper.readTree(normalResp.body());
        assertThat(normalJson.path("ok").asBoolean(false)).isTrue();
        JsonNode advColacion = findIssueByCode(normalJson.path("advertencias_detalle"), "TAREA_EN_COLACION");
        assertThat(advColacion).isNotNull();
        assertThat(advColacion.path("severidad").asString()).isEqualTo("advertencia");
        assertThat(advColacion.path("valor").asString()).isEqualTo("13:00");
        assertThat(advColacion.path("mensaje").asString()).contains("T-HORM-LOSA");

        // Mismo archivo con ?estricto=true -> 400 (ok: false) y TAREA_EN_COLACION promovida a error
        HttpResponse<String> estrictoResp = httpPostMultipartXlsx(
                "/api/plan?estricto=true", "archivo", "obra_ejemplo.xlsx", obraEjemploBytes
        );
        assertThat(estrictoResp.statusCode()).isEqualTo(400);
        JsonNode estrictoJson = objectMapper.readTree(estrictoResp.body());
        assertThat(estrictoJson.path("ok").asBoolean(true)).isFalse();
        JsonNode errColacion = findIssueByCode(estrictoJson.path("errores_detalle"), "TAREA_EN_COLACION");
        assertThat(errColacion).isNotNull();
        assertThat(errColacion.path("severidad").asString()).isEqualTo("error");
        assertThat(errColacion.path("mensaje").asString()).contains("T-HORM-LOSA");
    }

    @Test
    void dryRunPersistenciaHistorialRestauracionYActuator() throws Exception {
        long countInicial = planObraRepository.count();

        // v1: OBRA-QA-1, zona Z-1
        byte[] excelV1 = buildPlanExcel(PlanData.minimal("OBRA-QA-1", "Z-1", "C-QA1", "M-QA1", "T-QA1", "W-911"), wb -> {});
        HttpResponse<String> respV1 = httpPostMultipartXlsx(
                "/api/plan?cargado_por=qa_bot", "archivo", "obra_qa_v1.xlsx", excelV1
        );
        assertThat(respV1.statusCode()).isEqualTo(200);
        JsonNode jsonV1 = objectMapper.readTree(respV1.body());
        assertThat(jsonV1.path("ok").asBoolean(false)).isTrue();
        JsonNode almV1 = jsonV1.path("almacenamiento");
        long idV1 = almV1.path("plan_id").asLong();
        int versionV1 = almV1.path("version").asInt();
        assertThat(idV1).isPositive();
        assertThat(versionV1).isPositive();
        assertThat(almV1.path("checksum_sha256").asString()).matches(SHA256_PATTERN);
        assertThat(almV1.path("activo").asBoolean(false)).isTrue();
        assertThat(almV1.path("origen").asString()).isEqualTo("excel");
        assertThat(almV1.path("persistido_en_bd").asBoolean(false)).isTrue();
        assertThat(planObraRepository.count()).isEqualTo(countInicial + 1);

        // Dry-run con plan distinto NO modifica BD ni GET /api/plan
        byte[] excelDry = buildPlanExcel(PlanData.minimal("OBRA-DRY-RUN", "Z-D1", "C-DRY", "M-DRY", "T-DRY", "W-912"), wb -> {});
        HttpResponse<String> dryResp = httpPostMultipartXlsx("/api/plan/validar", "archivo", "dry_run.xlsx", excelDry);
        assertThat(dryResp.statusCode()).isEqualTo(200);
        JsonNode dryJson = objectMapper.readTree(dryResp.body());
        assertThat(dryJson.path("ok").asBoolean(false)).isTrue();
        assertThat(dryJson.path("guardado").asBoolean(true)).isFalse();
        assertThat(planObraRepository.count()).isEqualTo(countInicial + 1);
        assertThat(objectMapper.readTree(httpGet("/api/plan").body()).path("obra").path("id").asString())
                .isEqualTo("OBRA-QA-1");

        // v2: OBRA-QA-2, zonas Z-A y Z-B
        byte[] excelV2 = buildPlanExcel(PlanData.minimal("OBRA-QA-2", "Z-A", "C-QA2", "M-QA2", "T-QA2", "W-913"), wb -> {
            appendRow(wb.getSheet("Zonas"), "Z-B", "Zona Secundaria QA", "no", 6);
        });
        HttpResponse<String> respV2 = httpPostMultipartXlsx("/api/plan", "archivo", "obra_qa_v2.xlsx", excelV2);
        assertThat(respV2.statusCode()).isEqualTo(200);
        JsonNode almV2 = objectMapper.readTree(respV2.body()).path("almacenamiento");
        long idV2 = almV2.path("plan_id").asLong();
        int versionV2 = almV2.path("version").asInt();
        assertThat(versionV2).isEqualTo(versionV1 + 1);
        assertThat(almV2.path("activo").asBoolean(false)).isTrue();
        assertThat(planObraRepository.findById(idV1).orElseThrow().isActivo()).isFalse();
        assertThat(planObraRepository.findById(idV2).orElseThrow().isActivo()).isTrue();

        // Simular reinicio de memoria y restaurar desde BD
        planActivoStore.actualizarPlan(Map.of());
        assertThat(planActivoStore.getPlan()).isEmpty();
        assertThat(planActivoStore.restaurarDesdeBdSiExiste()).isTrue();
        JsonNode trasReinicio = objectMapper.readTree(httpGet("/api/plan").body());
        assertThat(trasReinicio.path("obra").path("id").asString()).isEqualTo("OBRA-QA-2");
        assertThat(trasReinicio.path("zonas")).hasSize(2);

        // Estado e historial
        JsonNode estado = objectMapper.readTree(httpGet("/api/plan/estado").body());
        assertThat(estado.path("obra_id").asString()).isEqualTo("OBRA-QA-2");
        assertThat(estado.path("persistido_en_bd").asBoolean(false)).isTrue();
        assertThat(estado.path("versiones_almacenadas").asLong()).isGreaterThanOrEqualTo(2L);

        JsonNode historial = objectMapper.readTree(httpGet("/api/plan/historial").body());
        assertThat(historial.isArray()).isTrue();
        assertThat(historial.get(0).path("plan_id").asLong()).isEqualTo(idV2);
        assertThat(historial.get(1).path("plan_id").asLong()).isEqualTo(idV1);

        HttpResponse<String> detalleV1Resp = httpGet("/api/plan/historial/" + idV1);
        assertThat(detalleV1Resp.statusCode()).isEqualTo(200);
        JsonNode detalleV1 = objectMapper.readTree(detalleV1Resp.body());
        assertThat(detalleV1.path("obra_id").asString()).isEqualTo("OBRA-QA-1");
        assertThat(detalleV1.path("plan").path("obra").path("id").asString()).isEqualTo("OBRA-QA-1");

        HttpResponse<String> notFoundResp = httpGet("/api/plan/historial/999999");
        assertThat(notFoundResp.statusCode()).isEqualTo(404);

        // Activar version v1
        HttpResponse<String> activarResp = httpPostEmpty("/api/plan/historial/" + idV1 + "/activar");
        assertThat(activarResp.statusCode()).isEqualTo(200);
        JsonNode activarJson = objectMapper.readTree(activarResp.body());
        assertThat(activarJson.path("ok").asBoolean(false)).isTrue();
        assertThat(activarJson.path("restaurado").asBoolean(false)).isTrue();
        assertThat(activarJson.path("obra_id").asString()).isEqualTo("OBRA-QA-1");
        assertThat(objectMapper.readTree(httpGet("/api/plan").body()).path("obra").path("id").asString())
                .isEqualTo("OBRA-QA-1");
        assertThat(planObraRepository.findById(idV1).orElseThrow().isActivo()).isTrue();
        assertThat(planObraRepository.findById(idV2).orElseThrow().isActivo()).isFalse();

        // Actuator health y metrics
        HttpResponse<String> healthResp = httpGet("/actuator/health");
        assertThat(healthResp.statusCode()).isEqualTo(200);
        JsonNode health = objectMapper.readTree(healthResp.body());
        assertThat(health.path("status").asString()).isEqualTo("UP");
        JsonNode planHealth = health.path("components").path("planObra");
        assertThat(planHealth.path("status").asString()).isEqualTo("UP");
        assertThat(planHealth.path("details").path("obra_id").asString()).isEqualTo("OBRA-QA-1");
        assertThat(planHealth.path("details").has("versiones_almacenadas")).isTrue();
        assertThat(planHealth.path("details").path("versiones_almacenadas").asLong()).isGreaterThanOrEqualTo(2L);

        HttpResponse<String> metricsResp = httpGet("/actuator/metrics/gremtech.plan.cargas.ok");
        assertThat(metricsResp.statusCode()).isEqualTo(200);
    }

    private void assertZeroBlue(byte[] xlsxBytes, String label) throws Exception {
        // 1. Inspeccion de XML crudo dentro del ZIP OOXML
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(xlsxBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (!name.endsWith(".xml")) {
                    continue;
                }
                String xml = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(xml)
                        .as("TableStyleMedium9 prohibido en %s (%s)", label, name)
                        .doesNotContain("TableStyleMedium9");

                if (name.equals("xl/styles.xml")
                        || name.startsWith("xl/worksheets/")
                        || name.startsWith("xl/theme/")) {
                    Matcher rgbMatcher = XML_RGB_PATTERN.matcher(xml);
                    while (rgbMatcher.find()) {
                        String hex = rgbMatcher.group(1);
                        assertHexNotBlue(hex, label + " -> " + name);
                    }
                    if (name.startsWith("xl/theme/") || xml.contains("clrScheme")) {
                        Matcher valMatcher = XML_THEME_VAL_PATTERN.matcher(xml);
                        while (valMatcher.find()) {
                            assertHexNotBlue(valMatcher.group(1), label + " -> " + name + " (theme)");
                        }
                    }
                }
            }
        }

        // 2. Inspeccion de estilos, fuentes, colores y pestanas via Apache POI
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                XSSFSheet sheet = wb.getSheetAt(i);
                assertColorNotBlue(sheet.getTabColor(), label + " tabColor " + sheet.getSheetName());
            }
            for (int i = 0; i < wb.getNumberOfFonts(); i++) {
                XSSFFont font = wb.getFontAt(i);
                assertColorNotBlue(font.getXSSFColor(), label + " font#" + i);
            }
            for (int i = 0; i < wb.getNumCellStyles(); i++) {
                XSSFCellStyle style = wb.getCellStyleAt(i);
                assertColorNotBlue(style.getFillForegroundXSSFColor(), label + " style#" + i + ".fg");
                assertColorNotBlue(style.getFillBackgroundXSSFColor(), label + " style#" + i + ".bg");
                assertColorNotBlue(style.getTopBorderXSSFColor(), label + " style#" + i + ".top");
                assertColorNotBlue(style.getBottomBorderXSSFColor(), label + " style#" + i + ".bottom");
                assertColorNotBlue(style.getLeftBorderXSSFColor(), label + " style#" + i + ".left");
                assertColorNotBlue(style.getRightBorderXSSFColor(), label + " style#" + i + ".right");
                assertColorNotBlue(style.getFont().getXSSFColor(), label + " style#" + i + ".font");
            }
        }
    }

    private void assertColorNotBlue(XSSFColor color, String context) {
        if (color == null || color.isAuto()) {
            return;
        }
        byte[] rgb = color.getRGB();
        if (rgb == null || rgb.length < 3) {
            return;
        }
        int r = rgb[0] & 0xFF;
        int g = rgb[1] & 0xFF;
        int b = rgb[2] & 0xFF;
        assertThat(b <= r && b <= g)
                .as("Color con componente azul detectado en %s: R=%d G=%d B=%d", context, r, g, b)
                .isTrue();
    }

    private void assertHexNotBlue(String hex, String context) {
        String rgb = hex.length() == 8 ? hex.substring(2) : hex;
        int r = Integer.parseInt(rgb.substring(0, 2), 16);
        int g = Integer.parseInt(rgb.substring(2, 4), 16);
        int b = Integer.parseInt(rgb.substring(4, 6), 16);
        assertThat(b <= r && b <= g)
                .as("Color XML azul detectado en %s: #%s (R=%d G=%d B=%d)", context, hex, r, g, b)
                .isTrue();
    }

    private List<String> extractRolesFromEsquema(JsonNode esquema) {
        for (JsonNode hoja : esquema.path("hojas")) {
            if ("Trabajadores".equals(hoja.path("nombre").asString())) {
                for (JsonNode col : hoja.path("columnas")) {
                    if ("rol".equals(col.path("nombre").asString())) {
                        List<String> roles = new ArrayList<>();
                        for (JsonNode item : col.path("valores_permitidos")) {
                            roles.add(item.asString());
                        }
                        return roles;
                    }
                }
            }
        }
        return List.of();
    }

    private void assertHasIssueCode(JsonNode issues, String expectedCode) {
        assertThat(findIssueByCode(issues, expectedCode))
                .as("Se esperaba codigo %s en %s", expectedCode, issues)
                .isNotNull();
    }

    private void assertHasIssue(JsonNode issues, String hoja, String columna, String codigo) {
        boolean found = false;
        for (JsonNode item : issues) {
            boolean matchHoja = hoja.equals(item.path("hoja").asString());
            boolean matchCol = columna == null
                    ? item.path("columna").isNull()
                    : columna.equals(item.path("columna").asString());
            boolean matchCod = codigo.equals(item.path("codigo").asString());
            if (matchHoja && matchCol && matchCod) {
                found = true;
                break;
            }
        }
        assertThat(found)
                .as("Se esperaba issue (hoja=%s, columna=%s, codigo=%s) en %s", hoja, columna, codigo, issues)
                .isTrue();
    }

    private JsonNode findIssueByCode(JsonNode issues, String codigo) {
        for (JsonNode item : issues) {
            if (codigo.equals(item.path("codigo").asString())) {
                return item;
            }
        }
        return null;
    }

    @FunctionalInterface
    private interface WorkbookMutator {
        void mutate(XSSFWorkbook workbook);
    }

    private record PlanData(
            String obraId,
            String zonaId,
            String cuadrillaId,
            String maquinaId,
            String tareaId,
            String trabajadorId
    ) {
        static PlanData minimal(
                String obraId,
                String zonaId,
                String cuadrillaId,
                String maquinaId,
                String tareaId,
                String trabajadorId
        ) {
            return new PlanData(obraId, zonaId, cuadrillaId, maquinaId, tareaId, trabajadorId);
        }
    }

    private byte[] buildPlanExcel(PlanData data, WorkbookMutator mutator) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet obra = wb.createSheet("Obra");
            appendRow(obra, HEADERS_CANONICOS.get("Obra").toArray());
            appendRow(obra, data.obraId(), "Obra QA " + data.obraId(), "2026-12-19", "08:00", "18:00", "13:00", "14:00");

            Sheet zonas = wb.createSheet("Zonas");
            appendRow(zonas, HEADERS_CANONICOS.get("Zonas").toArray());
            appendRow(zonas, data.zonaId(), "Zona Principal QA", "sí", 8);

            Sheet cuadrillas = wb.createSheet("Cuadrillas");
            appendRow(cuadrillas, HEADERS_CANONICOS.get("Cuadrillas").toArray());
            appendRow(cuadrillas, data.cuadrillaId(), "Cuadrilla QA", 4, "moldaje", "08:00");

            Sheet maquinas = wb.createSheet("Maquinas");
            appendRow(maquinas, HEADERS_CANONICOS.get("Maquinas").toArray());
            appendRow(maquinas, data.maquinaId(), "grua_torre", data.zonaId(), "08:00", "18:00", "sí");

            Sheet tareas = wb.createSheet("Tareas");
            appendRow(tareas, HEADERS_CANONICOS.get("Tareas").toArray());
            appendRow(
                    tareas,
                    data.tareaId(),
                    "Tarea QA " + data.tareaId(),
                    data.zonaId(),
                    data.cuadrillaId(),
                    data.maquinaId(),
                    "09:00",
                    1.0,
                    2.0,
                    3.0,
                    "no",
                    "no",
                    "",
                    0,
                    "",
                    "no"
            );

            Sheet trabajadores = wb.createSheet("Trabajadores");
            appendRow(trabajadores, HEADERS_CANONICOS.get("Trabajadores").toArray());
            appendRow(
                    trabajadores,
                    data.trabajadorId(),
                    "Trabajador QA " + data.trabajadorId(),
                    "constructor",
                    data.cuadrillaId(),
                    "no",
                    "",
                    ""
            );

            mutator.mutate(wb);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private void appendRow(Sheet sheet, Object... values) {
        int nextRow = sheet.getPhysicalNumberOfRows() == 0 ? 0 : sheet.getLastRowNum() + 1;
        Row row = sheet.createRow(nextRow);
        for (int i = 0; i < values.length; i++) {
            Cell cell = row.createCell(i);
            Object val = values[i];
            if (val == null) {
                cell.setBlank();
            } else if (val instanceof Number num) {
                cell.setCellValue(num.doubleValue());
            } else if (val instanceof Boolean bool) {
                cell.setCellValue(bool);
            } else {
                cell.setCellValue(val.toString());
            }
        }
    }

    private HttpResponse<String> httpGet(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<byte[]> httpGetBytes(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<String> httpPostEmpty(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpPostEmptyMultipart(String path) throws Exception {
        String boundary = "----GremtechQAEmptyBoundary" + System.nanoTime();
        String body = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"otro\"\r\n\r\n"
                + "valor\r\n"
                + "--" + boundary + "--\r\n";
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> httpPostMultipartXlsx(
            String path,
            String fieldName,
            String filename,
            byte[] content
    ) throws Exception {
        String boundary = "----GremtechQAXlsxBoundary" + System.nanoTime();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + filename + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Type: " + XLSX_MEDIA_TYPE + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(content);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
