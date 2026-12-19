package cl.gremtech.backend.plan;

import cl.gremtech.backend.riesgo.RiesgoRealtimeService;
import cl.gremtech.backend.trabajador.TrabajadorEntity;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/plan")
public class PlanController {

    private final PlanActivoStore planActivoStore;
    private final ExcelPlanParser excelPlanParser;
    private final TrabajadorRepository trabajadorRepository;
    private final RiesgoRealtimeService riesgoRealtimeService;

    public PlanController(
            PlanActivoStore planActivoStore,
            ExcelPlanParser excelPlanParser,
            TrabajadorRepository trabajadorRepository,
            RiesgoRealtimeService riesgoRealtimeService
    ) {
        this.planActivoStore = planActivoStore;
        this.excelPlanParser = excelPlanParser;
        this.trabajadorRepository = trabajadorRepository;
        this.riesgoRealtimeService = riesgoRealtimeService;
    }

    @GetMapping
    public Map<String, Object> obtenerPlanActivo() {
        return planActivoStore.getPlan();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> cargarPlan(
            @RequestParam(value = "archivo", required = false) MultipartFile archivo,
            @RequestParam(value = "file", required = false) MultipartFile file
    ) {
        MultipartFile efectivo = (archivo != null && !archivo.isEmpty()) ? archivo : file;
        if (efectivo == null || efectivo.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(buildResponse(false, List.of("Debe adjuntar el archivo Excel en el campo 'archivo'"), null));
        }

        try {
            ExcelPlanParser.ParseResult result = excelPlanParser.parse(efectivo.getInputStream());
            if (!result.ok() || !result.errores().isEmpty()) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(buildResponse(false, result.errores(), null));
            }

            planActivoStore.actualizarPlan(result.plan());
            sincronizarTrabajadores(result.plan());
            LocalDate fechaPlan = extraerFechaPlan(result.plan());
            riesgoRealtimeService.invalidarYRecalcular("plan", fechaPlan);

            return ResponseEntity.ok(buildResponse(true, List.of(), result.plan()));
        } catch (IOException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(buildResponse(false, List.of("Error al leer el archivo subido: " + ex.getMessage()), null));
        }
    }

    private void sincronizarTrabajadores(Map<String, Object> plan) {
        Object trabajadoresObj = plan.get("trabajadores");
        if (!(trabajadoresObj instanceof List<?> lista)) {
            return;
        }
        for (Object item : lista) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            String id = asString(map.get("id"));
            if (id == null || id.isBlank()) {
                continue;
            }
            TrabajadorEntity entity = trabajadorRepository.findById(id).orElseGet(TrabajadorEntity::new);
            entity.setId(id);
            entity.setAlias(asString(map.get("alias")));
            entity.setRol(asString(map.get("rol")));
            entity.setCuadrilla(asString(map.get("cuadrilla")));
            Object consObj = map.get("consentimiento");
            boolean consentimiento = consObj instanceof Boolean b && b;
            entity.setConsentimiento(consentimiento);
            if (entity.getFirmadoPor() == null) {
                entity.setFirmadoPor("carga_plan");
            }
            if (entity.getAlcanceConsentimiento() == null) {
                entity.setAlcanceConsentimiento("seguridad_y_asistencia_obra");
            }
            String fechaStr = asString(map.get("fecha_consentimiento"));
            if (fechaStr != null && !fechaStr.isBlank()) {
                try {
                    entity.setFechaConsentimiento(LocalDate.parse(fechaStr));
                } catch (DateTimeParseException ignored) {
                    // Fecha opcional en Excel
                }
            }
            trabajadorRepository.save(entity);
        }
    }

    private Map<String, Object> buildResponse(boolean ok, List<String> errores, Map<String, Object> plan) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", ok);
        resp.put("errores", errores);
        resp.put("plan", plan);
        return resp;
    }

    private LocalDate extraerFechaPlan(Map<String, Object> plan) {
        if (plan == null) {
            return null;
        }
        Object obraObj = plan.get("obra");
        if (!(obraObj instanceof Map<?, ?> obraMap)) {
            return null;
        }
        String fechaStr = asString(obraMap.get("fecha"));
        if (fechaStr == null || fechaStr.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(fechaStr.trim());
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private String asString(Object value) {
        return value == null ? null : value.toString();
    }
}
