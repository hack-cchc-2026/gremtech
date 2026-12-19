package cl.gremtech.backend.alerta;

import cl.gremtech.backend.common.ContratoConstantes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/alertas")
public class AlertaController {

    private static final Logger log = LoggerFactory.getLogger(AlertaController.class);

    private final AlertaRepository alertaRepository;
    private final AlertaDispatchService alertaDispatchService;
    private final ObjectMapper objectMapper;

    public AlertaController(
            AlertaRepository alertaRepository,
            AlertaDispatchService alertaDispatchService,
            ObjectMapper objectMapper
    ) {
        this.alertaRepository = alertaRepository;
        this.alertaDispatchService = alertaDispatchService;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public ResponseEntity<List<AlertaResponse>> listarAlertas(
            @RequestParam(required = false) String zona
    ) {
        List<AlertaEntity> alertas = (zona != null && !zona.isBlank())
                ? alertaRepository.findTop50ByZonaOrderByTsDesc(zona)
                : alertaRepository.findTop50ByOrderByTsDesc();

        List<AlertaResponse> response = alertas.stream()
                .map(this::toResponse)
                .toList();
        return ResponseEntity.ok(response);
    }

    @PostMapping("/{id}/falso-positivo")
    public ResponseEntity<AlertaResponse> marcarFalsoPositivo(
            @PathVariable String id,
            @RequestBody(required = false) FalsoPositivoRequest request
    ) {
        AlertaEntity saved = alertaDispatchService.marcarFalsoPositivo(id, request != null ? request.motivo() : null);
        return ResponseEntity.ok(toResponse(saved));
    }

    private AlertaResponse toResponse(AlertaEntity entity) {
        return new AlertaResponse(
                entity.getId(),
                "alerta",
                entity.getCodigo(),
                entity.getZona(),
                entity.getSeveridad(),
                entity.getTrack(),
                entity.getTrabajador(),
                entity.getRol(),
                parseFaltantes(entity.getFaltantesJson()),
                entity.getMensaje(),
                parseDestinatarios(entity.getDestinatariosJson()),
                entity.isFalsoPositivo(),
                entity.getMotivoFalsoPositivo(),
                entity.getEscenaId(),
                ContratoConstantes.formatIso(entity.getTs()),
                parsePlan(entity.getPlanAccionJson())
        );
    }

    private Map<String, Object> parsePlan(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("No se pudo leer el plan de acción: {}", e.getMessage());
            return null;
        }
    }

    private List<String> parseFaltantes(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return (parsed == null || parsed.isEmpty()) ? null : parsed;
        } catch (Exception e) {
            log.warn("No se pudo deserializar faltantesJson '{}': {}", json, e.getMessage());
            return null;
        }
    }

    private List<String> parseDestinatarios(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return parsed != null ? parsed : List.of();
        } catch (Exception e) {
            log.warn("No se pudo deserializar destinatariosJson '{}': {}", json, e.getMessage());
            return List.of();
        }
    }
}
