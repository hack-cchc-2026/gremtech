package cl.gremtech.backend.recomendacion;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.restriccion.InstruccionEntity;
import cl.gremtech.backend.restriccion.InstruccionRepository;
import cl.gremtech.backend.restriccion.RestriccionEntity;
import cl.gremtech.backend.restriccion.RestriccionRepository;
import cl.gremtech.backend.riesgo.MotorClient;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class RecomendacionService {

    private static final Logger log = LoggerFactory.getLogger(RecomendacionService.class);
    private static final double ATRASO_MAX_DEFAULT_H = 0.5;

    private final RecomendacionRepository recomendacionRepository;
    private final InstruccionRepository instruccionRepository;
    private final RestriccionRepository restriccionRepository;
    private final MotorClient motorClient;
    private final PlanActivoStore planActivoStore;
    private final ObraWebSocketHandler webSocketHandler;
    private final ObjectMapper objectMapper;

    public RecomendacionService(
            RecomendacionRepository recomendacionRepository,
            InstruccionRepository instruccionRepository,
            RestriccionRepository restriccionRepository,
            MotorClient motorClient,
            PlanActivoStore planActivoStore,
            ObraWebSocketHandler webSocketHandler,
            ObjectMapper objectMapper
    ) {
        this.recomendacionRepository = recomendacionRepository;
        this.instruccionRepository = instruccionRepository;
        this.restriccionRepository = restriccionRepository;
        this.motorClient = motorClient;
        this.planActivoStore = planActivoStore;
        this.webSocketHandler = webSocketHandler;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public synchronized Map<String, Object> crearRecomendacion(String origenRaw, String alertaId) {
        String origen = (origenRaw == null || origenRaw.isBlank())
                ? "boton"
                : origenRaw.trim().toLowerCase(Locale.ROOT);

        if (!ContratoConstantes.ORIGENES_RECOMENDACION.contains(origen)) {
            throw new EventoValidacionException(
                    "Origen de recomendacion invalido",
                    List.of(new ValidationFieldError(
                            "origen",
                            origenRaw,
                            "Valores permitidos: " + ContratoConstantes.ORIGENES_RECOMENDACION
                    ))
            );
        }

        List<Map<String, Object>> observado = motorClient.construirObservado();
        Map<String, Object> optResult = motorClient.optimizar(
                planActivoStore.getPlan(),
                observado,
                ATRASO_MAX_DEFAULT_H
        );

        Map<String, Object> template = leerPlantillaRecomendacion();
        Map<String, Object> escenario = seleccionarEscenarioRecomendado(optResult, template);

        String recId = siguienteId("R-", recomendacionRepository.findAll().stream()
                .map(RecomendacionEntity::getId)
                .toList());

        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);

        RecomendacionEntity entity = new RecomendacionEntity();
        entity.setId(recId);
        entity.setEstado("borrador");
        entity.setOrigen(origen);
        entity.setAlertaId(alertaId != null && !alertaId.isBlank() ? alertaId.trim() : null);
        entity.setEscenarioId(asString(escenario.get("id")));
        entity.setResumen(construirResumen(escenario, template));
        entity.setExplicacion(asString(template.getOrDefault(
                "explicacion",
                "Recomendacion generada a partir de la simulacion Monte Carlo."
        )));
        entity.setEscenarioJson(toJson(escenario));
        entity.setCitasJson(toJson(template.getOrDefault("citas", List.of())));
        entity.setModelo(asString(template.getOrDefault("modelo", "claude-sonnet-5-5")));
        Object costoObj = template.get("costo_usd");
        entity.setCostoUsd(costoObj instanceof Number n ? n.doubleValue() : 0.07);
        Object esEjemploObj = optResult.get("es_ejemplo");
        entity.setEsEjemplo(esEjemploObj instanceof Boolean b ? b : true);
        entity.setCreadaEn(ahora);

        recomendacionRepository.save(entity);

        List<InstruccionEntity> instruccionesGuardadas = crearInstruccionesDesdePlantilla(recId, template);
        return toRecomendacionMap(entity, instruccionesGuardadas);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listarRecomendaciones() {
        List<RecomendacionEntity> todas = recomendacionRepository.findAllByOrderByCreadaEnDesc();
        List<InstruccionEntity> todasInstrucciones = instruccionRepository.findAll();

        Map<String, List<InstruccionEntity>> porRec = new LinkedHashMap<>();
        for (InstruccionEntity inst : todasInstrucciones) {
            if (inst.getRecomendacionId() != null) {
                porRec.computeIfAbsent(inst.getRecomendacionId(), k -> new ArrayList<>()).add(inst);
            }
        }
        porRec.values().forEach(list -> list.sort(Comparator.comparing(InstruccionEntity::getId)));

        List<Map<String, Object>> result = new ArrayList<>();
        for (RecomendacionEntity rec : todas) {
            result.add(toRecomendacionMap(rec, porRec.getOrDefault(rec.getId(), List.of())));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> obtenerRecomendacion(String id) {
        RecomendacionEntity entity = recomendacionRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Recomendacion no encontrada: " + id));
        List<InstruccionEntity> instrucciones = buscarInstruccionesPorRecomendacion(id);
        return toRecomendacionMap(entity, instrucciones);
    }

    @Transactional
    public synchronized Map<String, Object> decidir(String id, DecisionRequest request) {
        RecomendacionEntity entity = recomendacionRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Recomendacion no encontrada: " + id));

        if (request == null || request.decision() == null || request.decision().isBlank()) {
            throw new EventoValidacionException(
                    "Decision invalida",
                    List.of(new ValidationFieldError("decision", null, "Debe ser 'aprobada' o 'rechazada'"))
            );
        }

        String decision = request.decision().trim().toLowerCase(Locale.ROOT);
        if (!"aprobada".equals(decision) && !"rechazada".equals(decision)) {
            throw new EventoValidacionException(
                    "Decision invalida",
                    List.of(new ValidationFieldError("decision", request.decision(), "Debe ser 'aprobada' o 'rechazada'"))
            );
        }

        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        entity.setEstado(decision);
        entity.setMotivoDecision(request.motivo());
        entity.setUsuarioDecision(request.usuario());
        entity.setDecididaEn(ahora);
        recomendacionRepository.save(entity);

        List<InstruccionEntity> instrucciones = buscarInstruccionesPorRecomendacion(id);

        if ("aprobada".equals(decision)) {
            int nextRzNum = siguienteNumero("RZ-", restriccionRepository.findAll().stream()
                    .map(RestriccionEntity::getId)
                    .toList());

            for (InstruccionEntity inst : instrucciones) {
                inst.setEstado("enviada");
                inst.setEnviadaTs(ahora);
                instruccionRepository.save(inst);

                RestriccionEntity restriccion = new RestriccionEntity();
                restriccion.setId(String.format("RZ-%04d", nextRzNum++));
                restriccion.setInstruccionId(inst.getId());
                restriccion.setZona(inst.getZona());
                restriccion.setDesde(inst.getDesde());
                restriccion.setHasta(inst.getHasta());
                restriccion.setRolesPermitidosJson(inst.getRolesPermitidosJson());
                restriccion.setMotivo(inst.getMotivo());
                restriccion.setOrigen(inst.getOrigen());
                restriccion.setActiva(true);
                restriccion.setCreadaEn(ahora);
                restriccionRepository.save(restriccion);

                Map<String, Object> wsPayload = toWsInstruccionMap(inst, ahora);
                webSocketHandler.broadcast(wsPayload);
            }
        }

        return toRecomendacionMap(entity, instrucciones);
    }

    private List<InstruccionEntity> crearInstruccionesDesdePlantilla(String recId, Map<String, Object> template) {
        List<InstruccionEntity> guardadas = new ArrayList<>();
        Object instruccionesObj = template.get("instrucciones");
        if (!(instruccionesObj instanceof List<?> lista)) {
            return guardadas;
        }

        int nextInstNum = siguienteNumero("I-", instruccionRepository.findAll().stream()
                .map(InstruccionEntity::getId)
                .toList());

        for (Object item : lista) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            InstruccionEntity inst = new InstruccionEntity();
            inst.setId(String.format("I-%04d", nextInstNum++));
            inst.setRecomendacionId(recId);
            inst.setAccion(asString(map.get("accion")));
            inst.setZona(asString(map.get("zona")));
            inst.setDesde(asString(map.get("desde")));
            inst.setHasta(asString(map.get("hasta")));
            inst.setRolesPermitidosJson(toJson(map.get("roles_permitidos")));
            inst.setMotivo(asString(map.get("motivo")));
            inst.setOrigen(asString(map.get("origen")));
            inst.setDestinatariosJson(toJson(map.get("destinatarios")));
            inst.setMensajeVoz(asString(map.get("mensaje_voz")));
            inst.setEstado("borrador");
            guardadas.add(instruccionRepository.save(inst));
        }
        return guardadas;
    }

    private List<InstruccionEntity> buscarInstruccionesPorRecomendacion(String recomendacionId) {
        return instruccionRepository.findAll().stream()
                .filter(i -> recomendacionId.equals(i.getRecomendacionId()))
                .sorted(Comparator.comparing(InstruccionEntity::getId))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> seleccionarEscenarioRecomendado(
            Map<String, Object> optResult,
            Map<String, Object> template
    ) {
        String recomendadoId = asString(optResult.get("recomendado"));
        Object escenariosObj = optResult.get("escenarios");
        if (escenariosObj instanceof List<?> escenarios && !escenarios.isEmpty()) {
            for (Object item : escenarios) {
                if (item instanceof Map<?, ?> map && recomendadoId != null
                        && recomendadoId.equals(asString(map.get("id")))) {
                    return (Map<String, Object>) map;
                }
            }
            if (escenarios.getFirst() instanceof Map<?, ?> first) {
                return (Map<String, Object>) first;
            }
        }
        Object templateEsc = template.get("escenario");
        if (templateEsc instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    private String construirResumen(Map<String, Object> escenario, Map<String, Object> template) {
        String nombre = asString(escenario.get("nombre"));
        Object reduccion = escenario.get("reduccion_pct");
        Object atraso = escenario.get("atraso_h");
        if (nombre != null && reduccion != null && atraso != null) {
            return nombre + ": el riesgo de la jornada baja " + reduccion + "% con " + atraso + " h de atraso.";
        }
        String fallback = asString(template.get("resumen"));
        return fallback != null ? fallback : "Recomendacion de ajuste de plan";
    }

    private Map<String, Object> toRecomendacionMap(
            RecomendacionEntity entity,
            List<InstruccionEntity> instrucciones
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", entity.getId());
        map.put("estado", entity.getEstado());
        map.put("creada", ContratoConstantes.formatIso(entity.getCreadaEn()));
        map.put("origen", entity.getOrigen());
        if (entity.getAlertaId() != null) {
            map.put("alerta_id", entity.getAlertaId());
        }
        map.put("escenario", fromJsonMap(entity.getEscenarioJson()));
        map.put("resumen", entity.getResumen());
        map.put("explicacion", entity.getExplicacion());
        map.put("citas", fromJsonList(entity.getCitasJson()));
        map.put("instrucciones", instrucciones.stream().map(this::toInstruccionMap).toList());
        map.put("modelo", entity.getModelo());
        map.put("costo_usd", entity.getCostoUsd());
        map.put("es_ejemplo", entity.isEsEjemplo());
        if (entity.getDecididaEn() != null) {
            map.put("decidida", ContratoConstantes.formatIso(entity.getDecididaEn()));
            map.put("motivo_decision", entity.getMotivoDecision());
            map.put("usuario_decision", entity.getUsuarioDecision());
        }
        return map;
    }

    private Map<String, Object> toInstruccionMap(InstruccionEntity inst) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", inst.getId());
        map.put("recomendacion_id", inst.getRecomendacionId());
        map.put("accion", inst.getAccion());
        map.put("zona", inst.getZona());
        map.put("desde", inst.getDesde());
        map.put("hasta", inst.getHasta());
        map.put("roles_permitidos", fromJsonStringList(inst.getRolesPermitidosJson()));
        map.put("motivo", inst.getMotivo());
        map.put("origen", inst.getOrigen());
        map.put("destinatarios", fromJsonStringList(inst.getDestinatariosJson()));
        map.put("mensaje_voz", inst.getMensajeVoz());
        map.put("estado", inst.getEstado());
        return map;
    }

    private Map<String, Object> toWsInstruccionMap(InstruccionEntity inst, OffsetDateTime ts) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tipo", "instruccion");
        map.put("id", inst.getId());
        map.put("recomendacion_id", inst.getRecomendacionId());
        map.put("accion", inst.getAccion());
        map.put("zona", inst.getZona());
        map.put("desde", inst.getDesde());
        map.put("hasta", inst.getHasta());
        map.put("roles_permitidos", fromJsonStringList(inst.getRolesPermitidosJson()));
        map.put("motivo", inst.getMotivo());
        map.put("origen", inst.getOrigen());
        map.put("destinatarios", fromJsonStringList(inst.getDestinatariosJson()));
        map.put("mensaje_voz", inst.getMensajeVoz());
        map.put("estado", "enviada");
        map.put("ts", ContratoConstantes.formatIso(ts));
        return map;
    }

    private Map<String, Object> leerPlantillaRecomendacion() {
        Path file = planActivoStore.getEjemplosDir().resolve("recomendacion.json");
        if (!Files.exists(file)) {
            log.warn("No se encontro plantilla recomendacion.json en {}", file);
            return Map.of();
        }
        try {
            return objectMapper.readValue(file.toFile(), new TypeReference<Map<String, Object>>() {});
        } catch (Exception ex) {
            log.warn("Error leyendo plantilla recomendacion.json: {}", ex.getMessage());
            return Map.of();
        }
    }

    private String siguienteId(String prefix, List<String> existingIds) {
        return String.format("%s%04d", prefix, siguienteNumero(prefix, existingIds));
    }

    private int siguienteNumero(String prefix, List<String> existingIds) {
        int max = 0;
        for (String id : existingIds) {
            if (id != null && id.startsWith(prefix)) {
                try {
                    int num = Integer.parseInt(id.substring(prefix.length()));
                    if (num > max) {
                        max = num;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignorar IDs no numericos
                }
            }
        }
        return max + 1;
    }

    private String toJson(Object value) {
        if (value == null) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private Map<String, Object> fromJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private List<Object> fromJsonList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Object>>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private List<String> fromJsonStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String asString(Object value) {
        return value == null ? null : value.toString();
    }
}
