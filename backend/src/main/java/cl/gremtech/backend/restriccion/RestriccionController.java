package cl.gremtech.backend.restriccion;

import cl.gremtech.backend.agente.AgenteAreaService;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.coordinacion.MensajeAgenteService;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api")
public class RestriccionController {

    private static final int MAX_HALLAZGOS = 50;
    private static final int MAX_LARGO_HALLAZGO_ID = 64;
    private static final int MAX_HALLAZGOS_EN_TEXTO = 5;

    private final RestriccionRepository restriccionRepository;
    private final InstruccionRepository instruccionRepository;
    private final InstruccionInspeccionService instruccionInspeccionService;
    private final EmpresaRegistryService empresaRegistryService;
    private final MensajeAgenteService mensajeAgenteService;
    private final ObjectMapper objectMapper;
    private final AgenteAreaService agenteAreaService;

    public RestriccionController(
            RestriccionRepository restriccionRepository,
            InstruccionRepository instruccionRepository,
            InstruccionInspeccionService instruccionInspeccionService,
            EmpresaRegistryService empresaRegistryService,
            MensajeAgenteService mensajeAgenteService,
            ObjectMapper objectMapper,
            AgenteAreaService agenteAreaService
    ) {
        this.restriccionRepository = restriccionRepository;
        this.instruccionRepository = instruccionRepository;
        this.instruccionInspeccionService = instruccionInspeccionService;
        this.empresaRegistryService = empresaRegistryService;
        this.mensajeAgenteService = mensajeAgenteService;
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

    /**
     * Instrucciones que el terreno todavía no termina (enviada o recibida), de la más nueva a la más antigua.
     * El celular las pide al conectarse: una instrucción enviada antes de abrir la página no se pierde.
     */
    @GetMapping("/instrucciones/pendientes")
    public List<Map<String, Object>> instruccionesPendientes() {
        return instruccionRepository.findAllByOrderByEnviadaTsDesc().stream()
                .filter(i -> "enviada".equals(i.getEstado()) || "recibida".equals(i.getEstado()))
                .limit(10)
                .map(this::toInstruccionPendienteMap)
                .toList();
    }

    @PostMapping("/instrucciones/inspeccionar")
    public ResponseEntity<Map<String, Object>> crearInspeccion(
            @RequestBody InstruccionInspeccionRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instruccionInspeccionService.crearInspeccion(request));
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

        String camara = (request.camara() != null && !request.camara().isBlank())
                ? request.camara().trim()
                : null;
        if (camara != null) {
            empresaRegistryService.validarORegistrarCamara(
                    camara,
                    empresaRegistryService.obtenerTenantActual().empresaId()
            );
        }

        List<String> hallazgos = normalizarHallazgos(request.hallazgos());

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

        InstruccionEntity entity = instruccionRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Instruccion no encontrada: " + id));

        // El portador marca «cumplida» desde el celular sin listar alertas: los hallazgos son las
        // alertas de esa zona creadas desde que se pidió la inspección.
        if ("cumplida".equals(estado) && hallazgos.isEmpty() && "inspeccionar".equals(entity.getAccion())) {
            hallazgos = instruccionInspeccionService.hallazgosDesdeInstruccion(entity);
        }

        entity.setEstado(estado);
        entity.setCamaraAcuse(camara);
        entity.setAcuseTs(acuseTs);
        if (request.hallazgos() != null || !hallazgos.isEmpty()) {
            entity.setHallazgosJson(hallazgos.isEmpty() ? null : toJson(hallazgos));
        }

        InstruccionEntity saved = instruccionRepository.save(entity);

        String accionAgente = ("cumplida".equals(estado) && !hallazgos.isEmpty()) ? "hallazgo" : "acusa";
        String alertaId = hallazgos.isEmpty() ? null : hallazgos.getFirst();
        String textoAgente = construirTextoAcuse(saved.getId(), estado, camara, accionAgente, hallazgos);
        mensajeAgenteService.publicar(
                "terreno",
                "area",
                accionAgente,
                saved.getZona(),
                textoAgente,
                saved.getId(),
                alertaId,
                null,
                "plantilla",
                false
        );

        agenteAreaService.procesarAcuse(saved, estado, hallazgos);

        return toInstruccionResponse(saved);
    }

    private List<String> normalizarHallazgos(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (raw.size() > MAX_HALLAZGOS) {
            throw new EventoValidacionException(
                    "Demasiados hallazgos en el acuse",
                    List.of(new ValidationFieldError(
                            "hallazgos",
                            raw.size() + " elementos",
                            "Maximo permitido: " + MAX_HALLAZGOS
                    ))
            );
        }
        Set<String> normalizados = new LinkedHashSet<>();
        for (String item : raw) {
            if (item == null || item.isBlank()) {
                throw new EventoValidacionException(
                        "Hallazgo invalido en el acuse",
                        List.of(new ValidationFieldError("hallazgos", item, "Cada ID de hallazgo debe ser no vacio"))
                );
            }
            String trimmed = item.trim();
            if (trimmed.length() > MAX_LARGO_HALLAZGO_ID) {
                throw new EventoValidacionException(
                        "ID de hallazgo demasiado largo",
                        List.of(new ValidationFieldError(
                                "hallazgos",
                                trimmed.length() + " caracteres",
                                "Cada ID de hallazgo no debe superar " + MAX_LARGO_HALLAZGO_ID + " caracteres"
                        ))
                );
            }
            normalizados.add(trimmed);
        }
        return new ArrayList<>(normalizados);
    }

    private String construirTextoAcuse(
            String instruccionId,
            String estado,
            String camara,
            String accionAgente,
            List<String> hallazgos
    ) {
        if ("hallazgo".equals(accionAgente)) {
            int mostrados = Math.min(hallazgos.size(), MAX_HALLAZGOS_EN_TEXTO);
            String lista = String.join(", ", hallazgos.subList(0, mostrados));
            if (hallazgos.size() > mostrados) {
                lista = lista + ", ...";
            }
            return "Inspección " + instruccionId + " cumplida con "
                    + hallazgos.size() + " hallazgo(s): " + lista + ".";
        }
        String sufijoCamara = camara != null ? " (" + camara + ")" : "";
        return "Acuse de instrucción " + instruccionId + ": " + estado + sufijoCamara + ".";
    }

    private Map<String, Object> toInstruccionPendienteMap(InstruccionEntity i) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tipo", "instruccion");
        map.put("id", i.getId());
        map.put("recomendacion_id", i.getRecomendacionId());
        map.put("accion", i.getAccion());
        map.put("zona", i.getZona());
        map.put("desde", i.getDesde());
        map.put("hasta", i.getHasta());
        map.put("roles_permitidos", parseStringList(i.getRolesPermitidosJson()));
        map.put("motivo", i.getMotivo());
        map.put("prioridad", i.getPrioridad());
        map.put("origen", i.getOrigen());
        map.put("destinatarios", parseStringList(i.getDestinatariosJson()));
        map.put("mensaje_voz", i.getMensajeVoz());
        map.put("estado", i.getEstado());
        map.put("ts", i.getEnviadaTs() == null ? null : ContratoConstantes.formatIso(i.getEnviadaTs()));
        return map;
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
        if (inst.getPrioridad() != null) {
            map.put("prioridad", inst.getPrioridad());
        }
        map.put("origen", inst.getOrigen());
        map.put("destinatarios", parseStringList(inst.getDestinatariosJson()));
        map.put("mensaje_voz", inst.getMensajeVoz());
        map.put("estado", inst.getEstado());
        map.put("camara", inst.getCamaraAcuse());
        List<String> hallazgos = parseStringList(inst.getHallazgosJson());
        if (!hallazgos.isEmpty()) {
            map.put("hallazgos", hallazgos);
        }
        map.put("acuse_ts", ContratoConstantes.formatIso(inst.getAcuseTs()));
        map.put("enviada_ts", ContratoConstantes.formatIso(inst.getEnviadaTs()));
        return map;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "[]";
        }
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
