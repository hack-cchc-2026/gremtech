package cl.gremtech.backend.plan;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/plan")
public class PlanController {

    private static final String XLSX_MEDIA_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String HEADER_PLANTILLA_MODO = "X-Plantilla-Modo";
    private static final String HEADER_PLANTILLA_SIN_AZUL = "X-Plantilla-Sin-Azul";

    private final PlanActivoStore planActivoStore;
    private final PlanPersistenceService planPersistenceService;
    private final ExcelPlanTemplateService excelPlanTemplateService;
    private final ObjectMapper objectMapper;

    public PlanController(
            PlanActivoStore planActivoStore,
            PlanPersistenceService planPersistenceService,
            ExcelPlanTemplateService excelPlanTemplateService,
            ObjectMapper objectMapper
    ) {
        this.planActivoStore = planActivoStore;
        this.planPersistenceService = planPersistenceService;
        this.excelPlanTemplateService = excelPlanTemplateService;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public Map<String, Object> obtenerPlanActivo() {
        return planActivoStore.getPlan();
    }

    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> cargarPlan(
            @RequestParam(value = "archivo", required = false) MultipartFile archivo,
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "estricto", defaultValue = "false") boolean estricto,
            @RequestParam(value = "cargado_por", required = false) String cargadoPor
    ) {
        MultipartFile efectivo = (archivo != null && !archivo.isEmpty()) ? archivo : file;
        if (efectivo == null || efectivo.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(respuestaArchivoFaltante(
                            "ARCHIVO_FALTANTE",
                            "Debe adjuntar el archivo Excel en el campo 'archivo'",
                            false,
                            estricto
                    ));
        }

        try {
            Map<String, Object> result = planPersistenceService.cargarYAlmacenar(
                    efectivo.getBytes(),
                    efectivo.getOriginalFilename(),
                    estricto,
                    cargadoPor
            );
            boolean ok = Boolean.TRUE.equals(result.get("ok"));
            return ResponseEntity.status(ok ? HttpStatus.OK : HttpStatus.BAD_REQUEST).body(result);
        } catch (IOException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(respuestaArchivoFaltante(
                            "ARCHIVO_ILEGIBLE",
                            "Error al leer el archivo subido: " + ex.getMessage(),
                            false,
                            estricto
                    ));
        }
    }

    @PostMapping(value = "/validar", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> validarPlan(
            @RequestParam(value = "archivo", required = false) MultipartFile archivo,
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "estricto", defaultValue = "false") boolean estricto
    ) {
        MultipartFile efectivo = (archivo != null && !archivo.isEmpty()) ? archivo : file;
        if (efectivo == null || efectivo.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(respuestaArchivoFaltante(
                            "ARCHIVO_FALTANTE",
                            "Debe adjuntar el archivo Excel en el campo 'archivo'",
                            true,
                            estricto
                    ));
        }

        try {
            Map<String, Object> result = planPersistenceService.validarSinGuardar(
                    efectivo.getBytes(),
                    efectivo.getOriginalFilename(),
                    estricto
            );
            boolean ok = Boolean.TRUE.equals(result.get("ok"));
            return ResponseEntity.status(ok ? HttpStatus.OK : HttpStatus.BAD_REQUEST).body(result);
        } catch (IOException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(respuestaArchivoFaltante(
                            "ARCHIVO_ILEGIBLE",
                            "Error al leer el archivo subido: " + ex.getMessage(),
                            true,
                            estricto
                    ));
        }
    }

    @GetMapping(value = "/plantilla", produces = XLSX_MEDIA_TYPE)
    public ResponseEntity<byte[]> descargarPlantilla(
            @RequestParam(name = "con_ejemplo", defaultValue = "true") boolean conEjemplo
    ) {
        byte[] bytes;
        String modo;
        String filename;
        if (conEjemplo) {
            Map<String, Object> ejemplo = cargarPlanEjemploDesdeDisco();
            bytes = excelPlanTemplateService.generarDesdePlan(ejemplo);
            modo = "ejemplo";
            filename = "gremtech-plantilla-obra-ejemplo.xlsx";
        } else {
            bytes = excelPlanTemplateService.generarPlantillaVacia();
            modo = "vacia";
            filename = "gremtech-plantilla-obra.xlsx";
        }
        planPersistenceService.registrarDescargaPlantilla();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, XLSX_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HEADER_PLANTILLA_MODO, modo)
                .header(HEADER_PLANTILLA_SIN_AZUL, "true")
                .body(bytes);
    }

    @GetMapping(value = "/exportar", produces = XLSX_MEDIA_TYPE)
    public ResponseEntity<byte[]> exportarPlanActivo() {
        byte[] bytes = excelPlanTemplateService.generarDesdePlan(planActivoStore.getPlan());
        planPersistenceService.registrarDescargaPlantilla();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, XLSX_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"gremtech-plan-activo.xlsx\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HEADER_PLANTILLA_MODO, "plan_activo")
                .header(HEADER_PLANTILLA_SIN_AZUL, "true")
                .body(bytes);
    }

    @GetMapping("/esquema")
    public Map<String, Object> obtenerEsquema() {
        return excelPlanTemplateService.obtenerEsquemaPlantilla();
    }

    @GetMapping("/estado")
    public Map<String, Object> obtenerEstado() {
        return planPersistenceService.obtenerEstadoPlanActivo();
    }

    @GetMapping("/historial")
    public List<Map<String, Object>> listarHistorial(
            @RequestParam(required = false) Integer limit
    ) {
        return planPersistenceService.listarHistorial(limit);
    }

    @GetMapping("/historial/{id}")
    public Map<String, Object> obtenerPlanPorId(@PathVariable Long id) {
        return planPersistenceService.obtenerPlanPorId(id);
    }

    @PostMapping("/historial/{id}/activar")
    public Map<String, Object> activarPlanPorId(@PathVariable Long id) {
        return planPersistenceService.activarPlanPorId(id);
    }

    private Map<String, Object> cargarPlanEjemploDesdeDisco() {
        Path planFile = planActivoStore.getEjemplosDir().resolve("plan.json");
        if (Files.exists(planFile)) {
            try {
                return objectMapper.readValue(planFile.toFile(), new TypeReference<Map<String, Object>>() {});
            } catch (Exception ignored) {
                // Fallback al plan activo en memoria
            }
        }
        return planActivoStore.getPlan();
    }

    private Map<String, Object> respuestaArchivoFaltante(
            String codigo,
            String mensaje,
            boolean dryRun,
            boolean estricto
    ) {
        PlanValidationIssue issue = PlanValidationIssue.error("Archivo", null, "archivo", codigo, null, mensaje);
        Map<String, Object> resumen = new LinkedHashMap<>();
        resumen.put("nombre_archivo", null);
        resumen.put("estricto", estricto);
        resumen.put("zonas", 0);
        resumen.put("cuadrillas", 0);
        resumen.put("maquinas", 0);
        resumen.put("tareas", 0);
        resumen.put("trabajadores", 0);
        resumen.put("errores_count", 1);
        resumen.put("advertencias_count", 0);
        resumen.put("hojas_procesadas", List.of());

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", false);
        if (dryRun) {
            resp.put("guardado", false);
        }
        resp.put("errores", List.of(issue.toHumanString()));
        resp.put("errores_detalle", List.of(issue));
        resp.put("errores_por_hoja", Map.of("Archivo", List.of(issue)));
        resp.put("advertencias", List.of());
        resp.put("advertencias_detalle", List.of());
        resp.put("resumen", resumen);
        if (!dryRun) {
            resp.put("almacenamiento", null);
        }
        resp.put("plan", null);
        return resp;
    }
}
