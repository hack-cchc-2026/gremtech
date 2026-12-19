package cl.gremtech.backend.evento;

import cl.gremtech.backend.alerta.AlertaEntity;
import cl.gremtech.backend.alerta.AlertaRepository;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.restriccion.RestriccionEntity;
import cl.gremtech.backend.restriccion.RestriccionRepository;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class EventoService {

    private static final Logger log = LoggerFactory.getLogger(EventoService.class);

    private final EventoValidator eventoValidator;
    private final ObservacionRepository observacionRepository;
    private final AlertaRepository alertaRepository;
    private final RestriccionRepository restriccionRepository;
    private final PlanActivoStore planActivoStore;
    private final ObraWebSocketHandler obraWebSocketHandler;
    private final ObjectMapper objectMapper;
    private final long cooldownSegundos;

    private final AtomicLong alertaSecuencia = new AtomicLong(0);
    private final ConcurrentHashMap<String, OffsetDateTime> cooldownCache = new ConcurrentHashMap<>();

    public EventoService(
            EventoValidator eventoValidator,
            ObservacionRepository observacionRepository,
            AlertaRepository alertaRepository,
            RestriccionRepository restriccionRepository,
            PlanActivoStore planActivoStore,
            ObraWebSocketHandler obraWebSocketHandler,
            ObjectMapper objectMapper,
            @Value("${gremtech.alertas.cooldown-segundos:30}") long cooldownSegundos
    ) {
        this.eventoValidator = eventoValidator;
        this.observacionRepository = observacionRepository;
        this.alertaRepository = alertaRepository;
        this.restriccionRepository = restriccionRepository;
        this.planActivoStore = planActivoStore;
        this.obraWebSocketHandler = obraWebSocketHandler;
        this.objectMapper = objectMapper;
        this.cooldownSegundos = cooldownSegundos;
    }

    @PostConstruct
    void initSecuencia() {
        alertaSecuencia.set(alertaRepository.count());
    }

    public Map<String, Object> procesarEvento(EventoObservacionRequest request) {
        EventoValidado validado = eventoValidator.validar(request);

        List<EventoObservacionRequest.PersonaObservadaDto> personas = request.personas();
        List<EventoObservacionRequest.PeligroObservadoDto> peligros = request.peligros();

        int personasCount = personas.size();
        int noIdentificadas = 0;
        int sinCasco = 0;
        int sinChaleco = 0;
        int cercaDePeligro = 0;

        for (EventoObservacionRequest.PersonaObservadaDto p : personas) {
            if (Boolean.FALSE.equals(p.consentimiento())) {
                noIdentificadas++;
            }
            if (Boolean.FALSE.equals(p.casco())) {
                sinCasco++;
            }
            if (Boolean.FALSE.equals(p.chaleco())) {
                sinChaleco++;
            }
            if (p.cercaDe() != null && !p.cercaDe().isEmpty()) {
                cercaDePeligro++;
            }
        }

        Map<String, Object> observacionNormalizada = buildObservacionPayload(request, validado);

        ObservacionEntity entity = new ObservacionEntity();
        entity.setTs(validado.ts());
        entity.setFecha(validado.fecha());
        entity.setHora(validado.hora());
        entity.setCamara(request.camara());
        entity.setFuente(validado.fuenteNormalizada());
        entity.setZona(request.zona());
        entity.setFps(request.fps());
        entity.setPersonasCount(personasCount);
        entity.setNoIdentificadas(noIdentificadas);
        entity.setSinCasco(sinCasco);
        entity.setSinChaleco(sinChaleco);
        entity.setCercaDePeligro(cercaDePeligro);
        if (request.ambiente() != null) {
            entity.setTemperaturaC(request.ambiente().temperaturaC());
            entity.setHumedad(request.ambiente().humedad());
        }
        entity.setPayloadJson(toJson(observacionNormalizada));

        ObservacionEntity saved = observacionRepository.save(entity);

        // Broadcast de la observacion en vivo
        obraWebSocketHandler.broadcast(observacionNormalizada);

        // Evaluacion de reglas de alerta
        List<Map<String, Object>> alertasGeneradas = evaluarYRegistrarAlertas(request, validado);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", true);
        response.put("id", saved.getId());
        response.put("ts", ContratoConstantes.formatIso(validado.ts()));
        response.put("fecha", validado.fecha().toString());
        response.put("hora", validado.hora());
        response.put("zona", request.zona());
        response.put("fuente", validado.fuenteNormalizada());
        response.put("personas_count", personasCount);
        response.put("peligros_count", peligros.size());
        response.put("alertas_generadas", alertasGeneradas.size());
        response.put("alertas", alertasGeneradas);
        return response;
    }

    public List<Map<String, Object>> listarEventos(String zona, String fechaStr, int limit) {
        LocalDate fechaFiltro = null;
        if (fechaStr != null && !fechaStr.isBlank()) {
            try {
                fechaFiltro = LocalDate.parse(fechaStr.trim());
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("Formato de fecha invalido, se esperaba YYYY-MM-DD: " + fechaStr);
            }
        }

        int limite = Math.max(1, Math.min(limit, 100));
        boolean tieneZona = zona != null && !zona.isBlank();

        List<ObservacionEntity> base;
        if (fechaFiltro == null && limite <= 50) {
            base = tieneZona
                    ? observacionRepository.findTop50ByZonaOrderByTsDesc(zona)
                    : observacionRepository.findTop50ByOrderByTsDesc();
        } else {
            base = observacionRepository.findAll(Sort.by(Sort.Direction.DESC, "ts"));
        }

        LocalDate finalFechaFiltro = fechaFiltro;
        return base.stream()
                .filter(e -> !tieneZona || zona.equals(e.getZona()))
                .filter(e -> finalFechaFiltro == null || finalFechaFiltro.equals(e.getFecha()))
                .limit(limite)
                .map(this::toObservacionResumen)
                .toList();
    }

    private List<Map<String, Object>> evaluarYRegistrarAlertas(
            EventoObservacionRequest request,
            EventoValidado validado
    ) {
        List<Map<String, Object>> alertas = new ArrayList<>();
        String zona = request.zona();
        String nombreZona = resolverNombreZona(zona);
        OffsetDateTime ts = validado.ts();

        List<RestriccionEntity> restriccionesActivas = restriccionRepository.findByActivaTrueAndZona(zona);
        LocalTime horaEvento = ts.toLocalTime();

        // 1. Reglas por persona
        for (EventoObservacionRequest.PersonaObservadaDto p : request.personas()) {
            if (Boolean.FALSE.equals(p.consentimiento())) {
                emitirAlertaSiCorresponde(
                        alertas,
                        "PERSONA_NO_IDENTIFICADA",
                        zona,
                        "alta",
                        p.track(),
                        p.trabajador(),
                        p.rol(),
                        "Persona no identificada en " + nombreZona,
                        List.of("supervisor", "portador"),
                        ts
                );
            }

            if (Boolean.FALSE.equals(p.casco())) {
                emitirAlertaSiCorresponde(
                        alertas,
                        "SIN_CASCO",
                        zona,
                        "alta",
                        p.track(),
                        p.trabajador(),
                        p.rol(),
                        "Persona sin casco en " + nombreZona,
                        List.of("supervisor", "portador"),
                        ts
                );
            }

            if (Boolean.FALSE.equals(p.chaleco())) {
                emitirAlertaSiCorresponde(
                        alertas,
                        "SIN_CHALECO",
                        zona,
                        "media",
                        p.track(),
                        p.trabajador(),
                        p.rol(),
                        "Persona sin chaleco reflectante en " + nombreZona,
                        List.of("supervisor", "portador"),
                        ts
                );
            }

            if (p.cercaDe() != null && !p.cercaDe().isEmpty()) {
                String peligrosTexto = String.join(", ", p.cercaDe());
                emitirAlertaSiCorresponde(
                        alertas,
                        "CERCA_DE_PELIGRO",
                        zona,
                        "alta",
                        p.track(),
                        p.trabajador(),
                        p.rol(),
                        "Persona cerca de peligro (" + peligrosTexto + ") en " + nombreZona,
                        List.of("supervisor", "portador"),
                        ts
                );
            }

            // 2. Restricciones de zona activas
            for (RestriccionEntity r : restriccionesActivas) {
                if (!cubreHorario(r, horaEvento)) {
                    continue;
                }
                List<String> rolesPermitidos = parseStringList(r.getRolesPermitidosJson());
                String rolPersona = p.rol();
                boolean permitido = rolPersona != null && !rolPersona.isBlank() && rolesPermitidos.contains(rolPersona);
                if (!permitido) {
                    String etiquetaRol = (rolPersona != null && !rolPersona.isBlank())
                            ? capitalizar(rolPersona)
                            : "Persona sin rol autorizado";
                    String motivo = (r.getMotivo() != null && !r.getMotivo().isBlank())
                            ? r.getMotivo()
                            : "restriccion vigente " + r.getId();
                    String mensaje = etiquetaRol + " en " + nombreZona + " con restriccion activa (" + motivo
                            + "): solo " + String.join(", ", rolesPermitidos);
                    emitirAlertaSiCorresponde(
                            alertas,
                            "ZONA_RESTRINGIDA",
                            zona,
                            "alta",
                            p.track(),
                            p.trabajador(),
                            rolPersona,
                            mensaje,
                            List.of("supervisor", "portador"),
                            ts
                    );
                    break;
                }
            }
        }

        // 3. Capacidad de zona
        int capacidad = planActivoStore.getCapacidadZona(zona);
        if (request.personas().size() > capacidad) {
            emitirAlertaSiCorresponde(
                    alertas,
                    "ZONA_SOBRE_CAPACIDAD",
                    zona,
                    "alta",
                    null,
                    null,
                    null,
                    "Sobrecapacidad en " + nombreZona + ": " + request.personas().size()
                            + " personas (maximo " + capacidad + ")",
                    List.of("supervisor", "prevencionista"),
                    ts
            );
        }

        // 4. Material desordenado
        boolean hayDesorden = request.peligros().stream()
                .anyMatch(pel -> "material_desordenado".equals(pel.codigo())
                        || "PELIGRO:DESORDEN".equals(pel.codigo()));
        if (hayDesorden) {
            emitirAlertaSiCorresponde(
                    alertas,
                    "MATERIAL_DESORDENADO",
                    zona,
                    "media",
                    null,
                    null,
                    null,
                    "Material desordenado detectado en " + nombreZona,
                    List.of("supervisor", "prevencionista"),
                    ts
            );
        }

        return alertas;
    }

    private void emitirAlertaSiCorresponde(
            List<Map<String, Object>> destino,
            String codigo,
            String zona,
            String severidad,
            Integer track,
            String trabajador,
            String rol,
            String mensaje,
            List<String> destinatarios,
            OffsetDateTime ts
    ) {
        if (enCooldown(zona, codigo, track, ts)) {
            return;
        }

        String id = generarSiguienteAlertaId();
        AlertaEntity alerta = new AlertaEntity();
        alerta.setId(id);
        alerta.setCodigo(codigo);
        alerta.setZona(zona);
        alerta.setSeveridad(severidad);
        alerta.setTrack(track);
        alerta.setTrabajador(trabajador != null && !trabajador.isBlank() ? trabajador : null);
        alerta.setRol(rol != null && !rol.isBlank() ? rol : null);
        alerta.setMensaje(mensaje);
        alerta.setDestinatariosJson(toJson(destinatarios));
        alerta.setFalsoPositivo(false);
        alerta.setTs(ts);

        alertaRepository.save(alerta);

        Map<String, Object> wsPayload = buildWsAlertaPayload(alerta, destinatarios);
        obraWebSocketHandler.broadcast(wsPayload);
        destino.add(wsPayload);
    }

    private boolean enCooldown(String zona, String codigo, Integer track, OffsetDateTime ts) {
        if (cooldownSegundos <= 0) {
            return false;
        }
        String key = zona + "|" + codigo + "|" + (track != null ? track : "zona");
        AtomicBoolean bloqueada = new AtomicBoolean(false);
        cooldownCache.compute(key, (k, anterior) -> {
            if (anterior != null) {
                long diff = Duration.between(anterior, ts).getSeconds();
                if (diff >= 0 && diff < cooldownSegundos) {
                    bloqueada.set(true);
                    return anterior;
                }
            }
            return ts;
        });
        return bloqueada.get();
    }

    private String generarSiguienteAlertaId() {
        String id;
        do {
            long num = alertaSecuencia.incrementAndGet();
            id = String.format("A-%04d", num);
        } while (alertaRepository.existsById(id));
        return id;
    }

    private Map<String, Object> buildWsAlertaPayload(AlertaEntity alerta, List<String> destinatarios) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tipo", "alerta");
        map.put("id", alerta.getId());
        map.put("codigo", alerta.getCodigo());
        map.put("zona", alerta.getZona());
        map.put("severidad", alerta.getSeveridad());
        if (alerta.getTrack() != null) {
            map.put("track", alerta.getTrack());
        }
        if (alerta.getTrabajador() != null && !alerta.getTrabajador().isBlank()) {
            map.put("trabajador", alerta.getTrabajador());
        }
        if (alerta.getRol() != null && !alerta.getRol().isBlank()) {
            map.put("rol", alerta.getRol());
        }
        map.put("mensaje", alerta.getMensaje());
        map.put("destinatarios", destinatarios);
        map.put("ts", ContratoConstantes.formatIso(alerta.getTs()));
        return map;
    }

    private Map<String, Object> buildObservacionPayload(EventoObservacionRequest req, EventoValidado validado) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tipo", req.tipo());
        map.put("ts", ContratoConstantes.formatIso(validado.ts()));
        map.put("camara", req.camara());
        map.put("fuente", validado.fuenteNormalizada());
        map.put("zona", req.zona());
        map.put("fps", req.fps());
        map.put("personas", req.personas());
        map.put("peligros", req.peligros());
        if (req.ambiente() != null) {
            map.put("ambiente", req.ambiente());
        }
        return map;
    }

    private Map<String, Object> toObservacionResumen(ObservacionEntity e) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", e.getId());
        map.put("ts", ContratoConstantes.formatIso(e.getTs()));
        map.put("fecha", e.getFecha() != null ? e.getFecha().toString() : null);
        map.put("hora", e.getHora());
        map.put("camara", e.getCamara());
        map.put("fuente", e.getFuente());
        map.put("zona", e.getZona());
        map.put("fps", e.getFps());
        map.put("personas_count", e.getPersonasCount());
        map.put("no_identificadas", e.getNoIdentificadas());
        map.put("sin_casco", e.getSinCasco());
        map.put("sin_chaleco", e.getSinChaleco());
        map.put("cerca_de_peligro", e.getCercaDePeligro());
        map.put("temperatura_c", e.getTemperaturaC());
        map.put("humedad", e.getHumedad());
        return map;
    }

    private boolean cubreHorario(RestriccionEntity r, LocalTime horaEvento) {
        LocalTime desde = parseHora(r.getDesde());
        LocalTime hasta = parseHora(r.getHasta());
        if (desde == null || hasta == null) {
            return true;
        }
        if (!desde.isAfter(hasta)) {
            return !horaEvento.isBefore(desde) && !horaEvento.isAfter(hasta);
        }
        return !horaEvento.isBefore(desde) || !horaEvento.isAfter(hasta);
    }

    private LocalTime parseHora(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(valor.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private String resolverNombreZona(String zonaId) {
        Object zonasObj = planActivoStore.getPlan().get("zonas");
        if (zonasObj instanceof List<?> zonasList) {
            for (Object item : zonasList) {
                if (item instanceof Map<?, ?> zMap && zonaId.equals(zMap.get("id"))) {
                    Object nombre = zMap.get("nombre");
                    if (nombre instanceof String s && !s.isBlank()) {
                        return s;
                    }
                }
            }
        }
        if (zonaId != null && zonaId.startsWith("Z-") && zonaId.length() > 2) {
            return "Zona " + zonaId.substring(2);
        }
        return zonaId;
    }

    private String capitalizar(String texto) {
        if (texto == null || texto.isEmpty()) {
            return texto;
        }
        return Character.toUpperCase(texto.charAt(0)) + texto.substring(1);
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return parsed != null ? parsed : List.of();
        } catch (Exception e) {
            log.warn("No se pudo deserializar lista JSON '{}': {}", json, e.getMessage());
            return List.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.error("Error serializando objeto a JSON", e);
            return "{}";
        }
    }
}
