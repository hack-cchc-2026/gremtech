package cl.gremtech.backend.agente;

import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/agentes")
public class AgenteController {
    private final AgenteMensajeRepository repository;
    private final ObjectMapper objectMapper;

    public AgenteController(AgenteMensajeRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/conversacion")
    public List<Map<String, Object>> conversacion(
            @RequestParam(required = false) String fecha,
            @RequestParam(required = false) String zona,
            @RequestParam(defaultValue = "50") int limit
    ) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        final LocalDate fechaFiltro;
        if (fecha != null && !fecha.isBlank()) {
            try {
                fechaFiltro = LocalDate.parse(fecha);
            } catch (DateTimeParseException ex) {
                throw new IllegalArgumentException("Formato de fecha invalido, se esperaba YYYY-MM-DD");
            }
        } else {
            fechaFiltro = null;
        }

        List<AgenteMensajeEntity> mensajes = (zona != null && !zona.isBlank())
                ? repository.findAllByZonaOrderByTsDesc(zona, PageRequest.of(0, safeLimit))
                : repository.findAllByOrderByTsDesc(PageRequest.of(0, safeLimit));

        return mensajes.stream()
                .filter(item -> fechaFiltro == null
                        || item.getTs() != null
                        && item.getTs().toLocalDate().equals(fechaFiltro))
                .limit(safeLimit)
                .map(this::toMap)
                .toList();
    }

    private Map<String, Object> toMap(AgenteMensajeEntity entity) {
        Map<String, Object> refs = Map.of();
        if (entity.getRefsJson() != null && !entity.getRefsJson().isBlank()) {
            try {
                refs = objectMapper.readValue(entity.getRefsJson(), new TypeReference<Map<String, Object>>() {});
            } catch (Exception ignored) {
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tipo", "agente");
        payload.put("id", entity.getId());
        payload.put("ts", entity.getTs() == null ? null : entity.getTs().format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        payload.put("de", entity.getDe());
        payload.put("para", entity.getPara());
        payload.put("accion", entity.getAccion());
        payload.put("zona", entity.getZona());
        payload.put("texto", entity.getTexto());
        payload.put("refs", refs);
        payload.put("modelo", entity.getModelo());
        payload.put("es_ejemplo", entity.isEsEjemplo());
        return payload;
    }
}
