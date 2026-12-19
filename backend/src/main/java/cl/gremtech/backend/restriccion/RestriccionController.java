package cl.gremtech.backend.restriccion;

import cl.gremtech.backend.agente.AgenteAreaService;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class RestriccionController {

    private final RestriccionRepository restriccionRepository;
    private final InstruccionRepository instruccionRepository;
    private final ObjectMapper objectMapper;
    private final AgenteAreaService agenteAreaService;

    public RestriccionController(
            RestriccionRepository restriccionRepository,
            InstruccionRepository instruccionRepository,
            ObjectMapper objectMapper,
            AgenteAreaService agenteAreaService
    ) {
        this.restriccionRepository = restriccionRepository;
        this.instruccionRepository = instruccionRepository;
        this.objectMapper = objectMapper;
        this.agenteAreaService = agenteAreaService;
    }

    @GetMapping("/restricciones/vigentes")
    public Map<String, Object> obtenerRestriccionesVigentes() {
        List<Map<String, Object>> restricciones = restriccionRepository.findByActivaTrueOrderByIdAsc().stream()
                .map(this::toRestriccionMap)
                .toList();

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ts", ContratoConstantes.nowIso());
        response.put("restricciones", restricciones);
        return response;
    }

    @PostMapping("/instrucciones/{id}/acuse")
    public Map<String, Object> acusarInstruccion(
            @PathVariable String id,
            @RequestBody InstruccionAcuseRequest request
    ) {
        if (request == null || request.estado() == null || request.estado().isBlank()) {
            throw new EventoValidacionException(
                    "Estado de acuse invalido",
                    List.of(new ValidationFieldError(
                            "estado",
                            null,
                            "Valores permitidos: " + ContratoConstantes.ESTADOS_ACUSE
                    ))
            );
        }

        String estado = request.estado().trim().toLowerCase(Locale.ROOT);
        if (!ContratoConstantes.ESTADOS_ACUSE.contains(estado)) {
            throw new EventoValidacionException(
                    "Estado de acuse invalido",
                    List.of(new ValidationFieldError(
                            "estado",
                            request.estado(),
                            "Valores permitidos: " + ContratoConstantes.ESTADOS_ACUSE
                    ))
            );
        }

        InstruccionEntity entity = instruccionRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Instruccion no encontrada: " + id));

        OffsetDateTime acuseTs;
        if (request.ts() != null && !request.ts().isBlank()) {
            try {
                acuseTs = OffsetDateTime.parse(request.ts().trim());
            } catch (DateTimeParseException ex) {
                throw new EventoValidacionException(
                        "Timestamp de acuse invalido",
                        List.of(new ValidationFieldError("ts", request.ts(), "Debe ser ISO-8601 con zona horaria"))
                );
            }
        } else {
            acuseTs = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        }

        entity.setEstado(estado);
        entity.setCamaraAcuse(request.camara() != null && !request.camara().isBlank() ? request.camara().trim() : null);
        entity.setAcuseTs(acuseTs);
        if (request.hallazgos() != null) {
            try {
                entity.setHallazgosJson(objectMapper.writeValueAsString(request.hallazgos()));
            } catch (Exception ex) {
                throw new EventoValidacionException(
                        "Hallazgos invalidos",
                        List.of(new ValidationFieldError("hallazgos", null, "No se pudo serializar la lista"))
                );
            }
        }

        InstruccionEntity saved = instruccionRepository.save(entity);
        agenteAreaService.procesarAcuse(saved, estado, acuseTs);
        return toInstruccionResponse(saved);
    }

    private Map<String, Object> toRestriccionMap(RestriccionEntity r) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", r.getId());
        map.put("zona", r.getZona());
        map.put("desde", r.getDesde());
        map.put("hasta", r.getHasta());
        map.put("roles_permitidos", parseStringList(r.getRolesPermitidosJson()));
        map.put("motivo", r.getMotivo());
        map.put("origen", r.getOrigen());
        return map;
    }

    private Map<String, Object> toInstruccionResponse(InstruccionEntity inst) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", inst.getId());
        map.put("recomendacion_id", inst.getRecomendacionId());
        map.put("accion", inst.getAccion());
        map.put("zona", inst.getZona());
        map.put("desde", inst.getDesde());
        map.put("hasta", inst.getHasta());
        map.put("roles_permitidos", parseStringList(inst.getRolesPermitidosJson()));
        map.put("motivo", inst.getMotivo());
        map.put("origen", inst.getOrigen());
        map.put("destinatarios", parseStringList(inst.getDestinatariosJson()));
        map.put("mensaje_voz", inst.getMensajeVoz());
        map.put("estado", inst.getEstado());
        map.put("camara", inst.getCamaraAcuse());
        map.put("acuse_ts", ContratoConstantes.formatIso(inst.getAcuseTs()));
        map.put("enviada_ts", ContratoConstantes.formatIso(inst.getEnviadaTs()));
        map.put("hallazgos", parseStringList(inst.getHallazgosJson()));
        return map;
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }
}
