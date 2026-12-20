package cl.gremtech.backend.alerta;

import cl.gremtech.backend.agente.AgenteMensajeEntity;
import cl.gremtech.backend.agente.AgenteMensajeRepository;
import cl.gremtech.backend.common.ConflictoRecursoException;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.recomendacion.RecomendacionService;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AlertaAtencionService {

    private static final Logger log = LoggerFactory.getLogger(AlertaAtencionService.class);
    private static final int USUARIO_MAX_CARACTERES = 120;
    private static final Pattern MENSAJE_ID_PATTERN = Pattern.compile("^M-(\\d+)$");
    private static final List<Integer> PATRON_VIBRACION_RECORDATORIO = List.of(350, 120, 350, 120, 500);
    private static final List<Integer> PATRON_VIBRACION_ESCALAMIENTO = List.of(500, 150, 500, 150, 800);

    private final AlertaRepository alertaRepository;
    private final AlertaAtencionHistorialRepository historialRepository;
    private final AlertaAtencionProperties properties;
    private final AlertaDispatchService alertaDispatchService;
    private final RecomendacionService recomendacionService;
    private final AgenteMensajeRepository agenteMensajeRepository;
    private final ObraWebSocketHandler webSocketHandler;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    private final AtomicLong agenteMensajeSecuencia = new AtomicLong(0);
    private final Object verificacionLock = new Object();

    public AlertaAtencionService(
            AlertaRepository alertaRepository,
            AlertaAtencionHistorialRepository historialRepository,
            AlertaAtencionProperties properties,
            AlertaDispatchService alertaDispatchService,
            RecomendacionService recomendacionService,
            AgenteMensajeRepository agenteMensajeRepository,
            ObraWebSocketHandler webSocketHandler,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.alertaRepository = alertaRepository;
        this.historialRepository = historialRepository;
        this.properties = properties;
        this.alertaDispatchService = alertaDispatchService;
        this.recomendacionService = recomendacionService;
        this.agenteMensajeRepository = agenteMensajeRepository;
        this.webSocketHandler = webSocketHandler;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @PostConstruct
    void init() {
        webSocketHandler.addSyncListener(this::enviarAlertasPendientesASesion);
        webSocketHandler.setSyncAlertasCallback(this::enviarAlertasPendientesASesion);
        webSocketHandler.setAlertaAcuseCallback(this::procesarAcusePorWs);

        Gauge.builder("gremtech.alertas.pendientes", alertaRepository, repo ->
                        repo.findAlertasAbiertasOrderByTsAsc().stream()
                                .filter(a -> "pendiente".equals(a.getEstadoAtencionEfectivo()))
                                .count())
                .description("Alertas pendientes de acuse")
                .register(meterRegistry);

        Gauge.builder("gremtech.alertas.bloqueantes", alertaRepository, repo ->
                        repo.findAlertasAbiertasOrderByTsAsc().stream()
                                .filter(AlertaEntity::isBloqueanteEfectivo)
                                .count())
                .description("Alertas abiertas con estado bloqueante")
                .register(meterRegistry);

        long maxMsg = 0;
        for (AgenteMensajeEntity msg : agenteMensajeRepository.findAll()) {
            if (msg.getId() == null) {
                continue;
            }
            Matcher matcher = MENSAJE_ID_PATTERN.matcher(msg.getId().trim());
            if (matcher.matches()) {
                try {
                    maxMsg = Math.max(maxMsg, Long.parseLong(matcher.group(1)));
                } catch (NumberFormatException ignored) {
                    // Ignorar IDs no numericos
                }
            }
        }
        agenteMensajeSecuencia.set(maxMsg);
    }

    @Scheduled(fixedDelayString = "${gremtech.alertas.atencion.check-interval-ms:15000}")
    void tareaProgramada() {
        if (!properties.isSchedulerEnabled()) {
            return;
        }
        try {
            verificarAlertasDesatendidas(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
        } catch (Exception e) {
            log.error("Error ejecutando verificacion periodica de atencion de alertas", e);
        }
    }

    public AlertaResponse obtenerPorId(String id) {
        AlertaEntity alerta = alertaRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Alerta no encontrada: " + id));
        return toResponse(alerta, OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
    }

    public List<AlertaAtencionHistorialResponse> obtenerHistorial(String id) {
        if (!alertaRepository.existsById(id)) {
            throw new RecursoNoEncontradoException("Alerta no encontrada: " + id);
        }
        return historialRepository.findByAlertaIdOrderByTsAscIdAsc(id).stream()
                .map(h -> new AlertaAtencionHistorialResponse(
                        h.getId(),
                        h.getAlertaId(),
                        h.getAccion(),
                        h.getEstadoAnterior(),
                        h.getEstadoNuevo(),
                        h.getUsuario(),
                        h.getRol(),
                        h.getNivelEscalamiento(),
                        h.getDetalle(),
                        ContratoConstantes.formatIso(h.getTs())
                ))
                .toList();
    }

    @Transactional
    public AlertaResponse acusarAlerta(String id, AlertaAcuseRequest request) {
        AlertaEntity alerta = alertaRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Alerta no encontrada: " + id));

        String estadoActual = alerta.getEstadoAtencionEfectivo();
        if ("descartada".equals(estadoActual)) {
            throw new ConflictoRecursoException("La alerta " + id + " ya fue descartada como falso positivo");
        }
        if ("atendida".equals(estadoActual)) {
            throw new ConflictoRecursoException("La alerta " + id + " ya fue atendida y cerrada");
        }

        String rol = validarRolObligatorio(request != null ? request.rol() : null);
        String usuario = validarUsuarioOpcional(request != null ? request.usuario() : null, rol);
        int nivel = alerta.getNivelEscalamientoEfectivo();
        String nota = validarNotaOpcional(request != null ? request.nota() : null, nivel >= 2);
        OffsetDateTime ts = parseTsOOActual(request != null ? request.ts() : null);

        alerta.setEstadoAtencion("en_atencion");
        alerta.setAcusadaPor(usuario);
        alerta.setRolAcuse(rol);
        alerta.setAcuseTs(ts);
        if (alerta.getTs() != null) {
            alerta.setTiempoRespuestaSeg(Math.max(0L, Duration.between(alerta.getTs(), ts).getSeconds()));
        }
        if (nota != null) {
            alerta.setNotaAcuse(nota);
        }

        AlertaEntity guardada = alertaRepository.save(alerta);

        String detalle = nota != null ? nota : "Acuse de recibo confirmado por " + rol;
        registrarHistorial(
                guardada.getId(),
                "ACUSADA",
                estadoActual,
                "en_atencion",
                usuario,
                rol,
                guardada.getNivelEscalamientoEfectivo(),
                detalle,
                ts
        );
        meterRegistry.counter("gremtech.alertas.acusadas").increment();

        emitirWsAtencion("acuse", guardada, usuario, rol, nota, ts);
        return toResponse(guardada, ts);
    }

    @Transactional
    public AlertaResponse atenderAlerta(String id, AlertaAtenderRequest request) {
        AlertaEntity alerta = alertaRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Alerta no encontrada: " + id));

        String estadoActual = alerta.getEstadoAtencionEfectivo();
        if ("descartada".equals(estadoActual)) {
            throw new ConflictoRecursoException("La alerta " + id + " fue descartada como falso positivo");
        }
        if ("atendida".equals(estadoActual)) {
            throw new ConflictoRecursoException("La alerta " + id + " ya fue atendida previamente");
        }

        String rol = validarRolObligatorio(request != null ? request.rol() : null);
        String usuario = validarUsuarioOpcional(request != null ? request.usuario() : null, rol);
        String accionTomada = validarTextoObligatorio(
                request != null ? request.accionTomada() : null,
                "accion_tomada",
                properties.getAccionMinCaracteres(),
                "Debe describir la accion correctiva tomada (minimo " + properties.getAccionMinCaracteres() + " caracteres)"
        );
        String criterioRiesgo = validarCriterioOpcional(request != null ? request.criterioRiesgo() : null);
        OffsetDateTime ts = parseTsOOActual(request != null ? request.ts() : null);

        if (alerta.getAcuseTs() == null) {
            alerta.setAcuseTs(ts);
            alerta.setAcusadaPor(usuario);
            alerta.setRolAcuse(rol);
            if (alerta.getTs() != null) {
                alerta.setTiempoRespuestaSeg(Math.max(0L, Duration.between(alerta.getTs(), ts).getSeconds()));
            }
        }

        alerta.setEstadoAtencion("atendida");
        alerta.setBloqueante(false);
        alerta.setAtendidaPor(usuario);
        alerta.setRolAtencion(rol);
        alerta.setAccionTomada(accionTomada);
        alerta.setAtendidaTs(ts);
        if (alerta.getTs() != null) {
            alerta.setTiempoResolucionSeg(Math.max(0L, Duration.between(alerta.getTs(), ts).getSeconds()));
        }
        if (criterioRiesgo != null) {
            alerta.setCriterioRiesgo(criterioRiesgo);
            alerta.setEvaluadaPor(usuario);
            alerta.setEvaluadaTs(ts);
        }

        AlertaEntity guardada = alertaRepository.save(alerta);
        alertaDispatchService.limpiarCooldownDeAlerta(guardada);

        registrarHistorial(
                guardada.getId(),
                "ATENDIDA",
                estadoActual,
                "atendida",
                usuario,
                rol,
                guardada.getNivelEscalamientoEfectivo(),
                accionTomada,
                ts
        );
        meterRegistry.counter("gremtech.alertas.atendidas").increment();

        emitirWsAtencion("atendida", guardada, usuario, rol, accionTomada, ts);
        return toResponse(guardada, ts);
    }

    @Transactional
    public void atenderPorEscenaDespejada(String alertaId, String motivo) {
        if (alertaId == null || alertaId.isBlank()) {
            return;
        }
        Optional<AlertaEntity> opt = alertaRepository.findById(alertaId);
        if (opt.isEmpty()) {
            return;
        }
        AlertaEntity alerta = opt.get();
        if (!alerta.isAbierta()) {
            return;
        }
        String estadoAnterior = alerta.getEstadoAtencionEfectivo();
        String motivoLimpio = ContratoConstantes.normalizarEspacios(motivo);
        String accionTomada = (motivoLimpio != null
                && motivoLimpio.length() >= properties.getAccionMinCaracteres()
                && motivoLimpio.length() <= properties.getTextoMaxCaracteres()
                && !ContratoConstantes.contieneRutChileno(motivoLimpio))
                ? motivoLimpio
                : "Peligro despejado en escena de terreno";
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);

        if (alerta.getAcuseTs() == null) {
            alerta.setAcuseTs(ahora);
            alerta.setAcusadaPor("supervisor");
            alerta.setRolAcuse("supervisor");
            if (alerta.getTs() != null) {
                alerta.setTiempoRespuestaSeg(Math.max(0L, Duration.between(alerta.getTs(), ahora).getSeconds()));
            }
        }
        alerta.setEstadoAtencion("atendida");
        alerta.setBloqueante(false);
        alerta.setAtendidaPor("supervisor");
        alerta.setRolAtencion("supervisor");
        alerta.setAccionTomada(accionTomada);
        alerta.setAtendidaTs(ahora);
        if (alerta.getTs() != null) {
            alerta.setTiempoResolucionSeg(Math.max(0L, Duration.between(alerta.getTs(), ahora).getSeconds()));
        }

        AlertaEntity guardada = alertaRepository.save(alerta);
        alertaDispatchService.limpiarCooldownDeAlerta(guardada);

        registrarHistorial(
                guardada.getId(),
                "ATENDIDA",
                estadoAnterior,
                "atendida",
                "supervisor",
                "supervisor",
                guardada.getNivelEscalamientoEfectivo(),
                accionTomada,
                ahora
        );
        meterRegistry.counter("gremtech.alertas.atendidas").increment();
        emitirWsAtencion("atendida", guardada, "supervisor", "supervisor", accionTomada, ahora);
    }

    @Transactional
    public AlertaResponse evaluarAlerta(String id, AlertaEvaluarRequest request) {
        AlertaEntity alerta = alertaRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Alerta no encontrada: " + id));

        if (request == null || request.criterioRiesgo() == null || request.criterioRiesgo().isBlank()) {
            throw new EventoValidacionException(
                    "Criterio de riesgo obligatorio",
                    List.of(new ValidationFieldError(
                            "criterio_riesgo",
                            null,
                            "Valores permitidos: " + ContratoConstantes.CRITERIOS_RIESGO_ALERTA
                    ))
            );
        }
        String criterio = validarCriterioOpcional(request.criterioRiesgo());
        String rol = (request.rol() == null || request.rol().isBlank())
                ? "prevencionista"
                : validarRolObligatorio(request.rol());
        String usuario = validarUsuarioOpcional(request.usuario(), rol);
        String nota = validarNotaOpcional(request.nota(), false);
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);

        String estadoActual = alerta.getEstadoAtencionEfectivo();
        alerta.setCriterioRiesgo(criterio);
        alerta.setEvaluadaPor(usuario);
        alerta.setEvaluadaTs(ahora);
        if ("alto".equals(criterio) && alerta.isAbierta()) {
            alerta.setSeveridadEfectiva("alta");
            alerta.setBloqueante(true);
        }
        AlertaEntity guardada = alertaRepository.save(alerta);

        String detalle = "Criterio de riesgo: " + criterio + (nota != null ? " — " + nota : "");
        registrarHistorial(
                guardada.getId(),
                "EVALUADA",
                estadoActual,
                estadoActual,
                usuario,
                rol,
                guardada.getNivelEscalamientoEfectivo(),
                detalle,
                ahora
        );

        emitirWsAtencion("evaluada", guardada, usuario, rol, detalle, ahora);
        return toResponse(guardada, ahora);
    }

    public Map<String, Object> verificarAlertasDesatendidas(OffsetDateTime ahoraRef) {
        OffsetDateTime ahora = ahoraRef != null ? ahoraRef : OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        int recordatoriosEmitidos = 0;
        int escalamientosEmitidos = 0;
        List<String> alertasEscaladas = new ArrayList<>();
        List<String> alertasRecordadas = new ArrayList<>();

        synchronized (verificacionLock) {
            List<AlertaEntity> abiertas = alertaRepository.findAlertasAbiertasOrderByTsAsc();
            for (AlertaEntity alerta : abiertas) {
                String estado = alerta.getEstadoAtencionEfectivo();
                String severidadEfectiva = alerta.getSeveridadEfectivaOrBase();
                long intervaloRecordatorio = properties.intervaloRecordatorioSegundosPara(severidadEfectiva);
                int maxRecordatorios = Math.max(0, properties.getMaxRecordatorios());

                if ("pendiente".equals(estado)) {
                    OffsetDateTime baseTs = alerta.getTs() != null ? alerta.getTs() : ahora;
                    long segundosSinAcuse = Math.max(0L, Duration.between(baseTs, ahora).getSeconds());
                    long slaAcuse = properties.slaAcuseSegundosPara(severidadEfectiva);

                    int targetNivel = alerta.getNivelEscalamientoEfectivo();
                    if (slaAcuse > 0 && segundosSinAcuse >= slaAcuse * 2L) {
                        targetNivel = Math.max(targetNivel, 2);
                    } else if (slaAcuse > 0 && segundosSinAcuse >= slaAcuse) {
                        targetNivel = Math.max(targetNivel, 1);
                    }

                    if (targetNivel > alerta.getNivelEscalamientoEfectivo()) {
                        escalarAlerta(
                                alerta,
                                targetNivel,
                                segundosSinAcuse,
                                "SLA de acuse vencido (" + segundosSinAcuse + " s sin respuesta)",
                                ahora
                        );
                        escalamientosEmitidos++;
                        alertasEscaladas.add(alerta.getId());
                    }

                    OffsetDateTime referenciaRecordatorio = alerta.getUltimoRecordatorioTs() != null
                            ? alerta.getUltimoRecordatorioTs()
                            : baseTs;
                    long segDesdeUltimoRec = Duration.between(referenciaRecordatorio, ahora).getSeconds();
                    if (intervaloRecordatorio > 0
                            && segDesdeUltimoRec >= intervaloRecordatorio
                            && alerta.getRecordatoriosEnviadosEfectivo() < maxRecordatorios) {
                        emitirRecordatorio(alerta, segundosSinAcuse, false, ahora);
                        recordatoriosEmitidos++;
                        alertasRecordadas.add(alerta.getId());
                    }
                } else if ("en_atencion".equals(estado)) {
                    OffsetDateTime acuseTs = alerta.getAcuseTs() != null
                            ? alerta.getAcuseTs()
                            : (alerta.getTs() != null ? alerta.getTs() : ahora);
                    long segundosDesdeAcuse = Math.max(0L, Duration.between(acuseTs, ahora).getSeconds());
                    long slaResolucion = properties.slaResolucionSegundosPara(severidadEfectiva);

                    if (slaResolucion > 0 && segundosDesdeAcuse >= slaResolucion) {
                        int nivelActual = alerta.getNivelEscalamientoEfectivo();
                        if (nivelActual < 2) {
                            int targetNivel = nivelActual + 1;
                            escalarAlerta(
                                    alerta,
                                    targetNivel,
                                    segundosDesdeAcuse,
                                    "SLA de resolucion vencido (" + segundosDesdeAcuse + " s desde acuse sin cierre)",
                                    ahora
                            );
                            escalamientosEmitidos++;
                            alertasEscaladas.add(alerta.getId());
                        } else if (!Boolean.TRUE.equals(alerta.getBloqueante())) {
                            alerta.setBloqueante(true);
                            alertaRepository.save(alerta);
                        }

                        OffsetDateTime referenciaRecordatorio = alerta.getUltimoRecordatorioTs() != null
                                ? alerta.getUltimoRecordatorioTs()
                                : acuseTs;
                        long segDesdeUltimoRec = Duration.between(referenciaRecordatorio, ahora).getSeconds();
                        if (intervaloRecordatorio > 0
                                && segDesdeUltimoRec >= intervaloRecordatorio
                                && alerta.getRecordatoriosEnviadosEfectivo() < maxRecordatorios) {
                            emitirRecordatorio(alerta, segundosDesdeAcuse, true, ahora);
                            recordatoriosEmitidos++;
                            alertasRecordadas.add(alerta.getId());
                        }
                    }
                }
            }
        }

        Map<String, Object> resultado = new LinkedHashMap<>();
        resultado.put("ts", ContratoConstantes.formatIso(ahora));
        resultado.put("recordatorios_emitidos", recordatoriosEmitidos);
        resultado.put("escalamientos_emitidos", escalamientosEmitidos);
        resultado.put("alertas_recordadas", alertasRecordadas);
        resultado.put("alertas_escaladas", alertasEscaladas);
        return resultado;
    }

    private void escalarAlerta(
            AlertaEntity alerta,
            int targetNivel,
            long segundosTranscurridos,
            String motivoEscalamiento,
            OffsetDateTime ahora
    ) {
        String estadoActual = alerta.getEstadoAtencionEfectivo();
        String severidadAntes = alerta.getSeveridadEfectivaOrBase();
        String nuevaSeveridad = severidadAntes;
        Set<String> destinatarios = new LinkedHashSet<>(parseDestinatarios(alerta.getDestinatariosJson()));

        if (targetNivel >= 1) {
            nuevaSeveridad = subirSeveridad(severidadAntes);
            destinatarios.add("supervisor");
            destinatarios.add("prevencionista");
        }
        if (targetNivel >= 2) {
            nuevaSeveridad = "alta";
            destinatarios.add("supervisor");
            destinatarios.add("prevencionista");
            destinatarios.add("jefe_obra");
        }

        alerta.setNivelEscalamiento(targetNivel);
        alerta.setSeveridadEfectiva(nuevaSeveridad);
        alerta.setBloqueante(true);
        alerta.setUltimoEscalamientoTs(ahora);
        alerta.setDestinatariosJson(toJson(new ArrayList<>(destinatarios)));

        boolean debeEscalarAgente = (targetNivel >= 2)
                || (targetNivel >= 1 && "alta".equalsIgnoreCase(alerta.getSeveridad()));
        String recomendacionId = alerta.getRecomendacionEscalamientoId();
        if (debeEscalarAgente && (recomendacionId == null || recomendacionId.isBlank())) {
            recomendacionId = escalarAlAgenteGeneral(alerta, targetNivel, ahora);
            if (recomendacionId != null) {
                alerta.setRecomendacionEscalamientoId(recomendacionId);
            }
        }

        alertaRepository.save(alerta);

        registrarHistorial(
                alerta.getId(),
                "ESCALADA",
                estadoActual,
                estadoActual,
                "sistema",
                null,
                targetNivel,
                motivoEscalamiento + ". Severidad: " + severidadAntes + " -> " + nuevaSeveridad
                        + ". Destinatarios: " + String.join(", ", destinatarios),
                ahora
        );
        meterRegistry.counter("gremtech.alertas.escalamientos").increment();

        String mensajeVoz = "Escalamiento nivel " + targetNivel + " en " + alerta.getZona()
                + ". Alerta sin resolver: " + alerta.getMensaje()
                + ". Se requiere atencion inmediata.";

        Map<String, Object> ws = new LinkedHashMap<>();
        ws.put("tipo", "alerta_escalamiento");
        ws.put("alerta_id", alerta.getId());
        ws.put("codigo", alerta.getCodigo());
        ws.put("zona", alerta.getZona());
        ws.put("estado_atencion", estadoActual);
        ws.put("severidad", alerta.getSeveridad());
        ws.put("severidad_efectiva", nuevaSeveridad);
        ws.put("nivel_escalamiento", targetNivel);
        ws.put("bloqueante", true);
        ws.put("segundos_sin_atencion", segundosTranscurridos);
        ws.put("detecciones_recurrentes", alerta.getDeteccionesRecurrentesEfectivas());
        ws.put("motivo", motivoEscalamiento);
        ws.put("mensaje", alerta.getMensaje());
        ws.put("mensaje_voz", mensajeVoz);
        ws.put("patron_vibracion", PATRON_VIBRACION_ESCALAMIENTO);
        ws.put("destinatarios", new ArrayList<>(destinatarios));
        if (recomendacionId != null) {
            ws.put("recomendacion_escalamiento_id", recomendacionId);
        }
        ws.put("ts", ContratoConstantes.formatIso(ahora));
        webSocketHandler.broadcast(ws);
    }

    private String escalarAlAgenteGeneral(AlertaEntity alerta, int nivel, OffsetDateTime ahora) {
        String recomendacionId = null;
        try {
            Map<String, Object> rec = recomendacionService.crearRecomendacion("escalamiento", alerta.getId());
            if (rec != null && rec.get("id") instanceof String idStr && !idStr.isBlank()) {
                recomendacionId = idStr;
            }
        } catch (Exception e) {
            log.warn("No se pudo crear recomendacion de escalamiento para alerta {}: {}", alerta.getId(), e.getMessage());
        }

        String texto = "Alerta " + alerta.getId() + " en " + alerta.getZona()
                + " escalada a nivel " + nivel + " por falta de atencion"
                + (recomendacionId != null ? ". Se preparo borrador " + recomendacionId + "." : ".");
        publicarMensajeAgenteEscalamiento(alerta, recomendacionId, texto, ahora);
        return recomendacionId;
    }

    private void publicarMensajeAgenteEscalamiento(
            AlertaEntity alerta,
            String recomendacionId,
            String texto,
            OffsetDateTime ahora
    ) {
        String id = "M-" + String.format("%04d", agenteMensajeSecuencia.incrementAndGet());
        while (agenteMensajeRepository.existsById(id)) {
            id = "M-" + String.format("%04d", agenteMensajeSecuencia.incrementAndGet());
        }

        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("instruccion_id", null);
        refs.put("alerta_id", alerta.getId());
        refs.put("recomendacion_id", recomendacionId);

        AgenteMensajeEntity msg = new AgenteMensajeEntity();
        msg.setId(id);
        msg.setTs(ahora);
        msg.setDe("terreno");
        msg.setPara("persona");
        msg.setAccion("escalamiento_alerta");
        msg.setZona(alerta.getZona());
        msg.setTexto(texto);
        msg.setRefsJson(toJson(refs));
        msg.setModelo("plantilla");
        msg.setEsEjemplo(true);
        agenteMensajeRepository.save(msg);

        Map<String, Object> ws = new LinkedHashMap<>();
        ws.put("tipo", "agente");
        ws.put("id", id);
        ws.put("ts", ContratoConstantes.formatIso(ahora));
        ws.put("de", "terreno");
        ws.put("para", "persona");
        ws.put("accion", "escalamiento_alerta");
        ws.put("zona", alerta.getZona());
        ws.put("texto", texto);
        ws.put("refs", refs);
        ws.put("modelo", "plantilla");
        ws.put("es_ejemplo", true);
        webSocketHandler.broadcast(ws);
    }

    private void emitirRecordatorio(
            AlertaEntity alerta,
            long segundosSinAtencion,
            boolean porResolucionVencida,
            OffsetDateTime ahora
    ) {
        int numero = alerta.getRecordatoriosEnviadosEfectivo() + 1;
        alerta.setRecordatoriosEnviados(numero);
        alerta.setUltimoRecordatorioTs(ahora);
        alertaRepository.save(alerta);

        int recurrencias = alerta.getDeteccionesRecurrentesEfectivas();
        String textoRecurrencia = recurrencias > 1
                ? " Peligro detectado " + recurrencias + " veces en camara."
                : "";
        String mensajeVoz = porResolucionVencida
                ? "Recordatorio " + numero + " en " + alerta.getZona()
                + ". Alerta acusada sin cierre: " + alerta.getMensaje()
                + ". Registre la accion correctiva." + textoRecurrencia
                : "Recordatorio " + numero + " en " + alerta.getZona()
                + ". Atencion pendiente: " + alerta.getMensaje() + "." + textoRecurrencia;

        String detalle = "Recordatorio #" + numero
                + (porResolucionVencida ? " (SLA de resolucion vencido)" : " (sin acuse)")
                + ", " + segundosSinAtencion + " s, recurrencias=" + recurrencias;

        registrarHistorial(
                alerta.getId(),
                "RECORDATORIO",
                alerta.getEstadoAtencionEfectivo(),
                alerta.getEstadoAtencionEfectivo(),
                "sistema",
                null,
                alerta.getNivelEscalamientoEfectivo(),
                detalle,
                ahora
        );
        meterRegistry.counter("gremtech.alertas.recordatorios").increment();

        Map<String, Object> ws = new LinkedHashMap<>();
        ws.put("tipo", "alerta_recordatorio");
        ws.put("alerta_id", alerta.getId());
        ws.put("codigo", alerta.getCodigo());
        ws.put("zona", alerta.getZona());
        ws.put("estado_atencion", alerta.getEstadoAtencionEfectivo());
        ws.put("severidad", alerta.getSeveridad());
        ws.put("severidad_efectiva", alerta.getSeveridadEfectivaOrBase());
        ws.put("nivel_escalamiento", alerta.getNivelEscalamientoEfectivo());
        ws.put("bloqueante", alerta.isBloqueanteEfectivo());
        ws.put("recordatorios_enviados", numero);
        ws.put("segundos_sin_atencion", segundosSinAtencion);
        ws.put("detecciones_recurrentes", recurrencias);
        ws.put("mensaje", alerta.getMensaje());
        ws.put("mensaje_voz", mensajeVoz);
        ws.put("patron_vibracion", PATRON_VIBRACION_RECORDATORIO);
        ws.put("destinatarios", parseDestinatarios(alerta.getDestinatariosJson()));
        ws.put("ts", ContratoConstantes.formatIso(ahora));
        webSocketHandler.broadcast(ws);
    }

    public Map<String, Object> obtenerBandejaPendientes(
            String rolFiltro,
            String zonaFiltro,
            String trabajadorFiltro,
            OffsetDateTime ahoraRef
    ) {
        OffsetDateTime ahora = ahoraRef != null ? ahoraRef : OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        String rolNorm = normalizarFiltro(rolFiltro);
        String zonaNorm = normalizarFiltro(zonaFiltro);
        String trabNorm = normalizarFiltro(trabajadorFiltro);

        List<AlertaEntity> filtradas = alertaRepository.findAlertasAbiertasOrderByTsAsc().stream()
                .filter(a -> zonaNorm == null || zonaNorm.equalsIgnoreCase(a.getZona()))
                .filter(a -> trabNorm == null || (a.getTrabajador() != null && trabNorm.equalsIgnoreCase(a.getTrabajador())))
                .filter(a -> rolNorm == null || contieneDestinatario(a, rolNorm))
                .sorted(Comparator
                        .comparing(AlertaEntity::isBloqueanteEfectivo).reversed()
                        .thenComparing(Comparator.comparingInt(AlertaEntity::getNivelEscalamientoEfectivo).reversed())
                        .thenComparing(Comparator.comparingInt((AlertaEntity a) -> pesoSeveridad(a.getSeveridadEfectivaOrBase())).reversed())
                        .thenComparing(AlertaEntity::getTs, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        List<AlertaResponse> responses = filtradas.stream()
                .map(a -> toResponse(a, ahora))
                .toList();

        long bloqueantes = filtradas.stream().filter(AlertaEntity::isBloqueanteEfectivo).count();
        long escaladas = filtradas.stream().filter(a -> a.getNivelEscalamientoEfectivo() > 0).count();
        long pendientesAcuse = filtradas.stream().filter(a -> "pendiente".equals(a.getEstadoAtencionEfectivo())).count();
        long enAtencion = filtradas.stream().filter(a -> "en_atencion".equals(a.getEstadoAtencionEfectivo())).count();
        List<String> zonasConBloqueo = filtradas.stream()
                .filter(AlertaEntity::isBloqueanteEfectivo)
                .map(AlertaEntity::getZona)
                .filter(z -> z != null && !z.isBlank())
                .distinct()
                .sorted()
                .toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ts", ContratoConstantes.formatIso(ahora));
        body.put("total", responses.size());
        body.put("pendientes_acuse", pendientesAcuse);
        body.put("en_atencion", enAtencion);
        body.put("bloqueantes", bloqueantes);
        body.put("escaladas", escaladas);
        body.put("requiere_atencion_inmediata", !responses.isEmpty() && (bloqueantes > 0 || pendientesAcuse > 0));
        body.put("alerta_prioritaria", responses.isEmpty() ? null : responses.getFirst());
        body.put("zonas_con_bloqueo", zonasConBloqueo);
        body.put("alertas", responses);
        return body;
    }

    public Map<String, Object> obtenerMetricasAtencion(OffsetDateTime ahoraRef) {
        OffsetDateTime ahora = ahoraRef != null ? ahoraRef : OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        List<AlertaEntity> todas = alertaRepository.findAll();

        long pendientes = 0;
        long enAtencion = 0;
        long atendidas = 0;
        long descartadas = 0;
        long escaladas = 0;
        long bloqueantesActivas = 0;
        long vencidas = 0;
        long totalRecordatorios = 0;

        long sumRespuesta = 0;
        long cntRespuesta = 0;
        long sumResolucion = 0;
        long cntResolucion = 0;

        Map<String, Long> porSeveridad = new TreeMap<>();
        Map<String, Long> porZona = new TreeMap<>();

        for (AlertaEntity a : todas) {
            String estado = a.getEstadoAtencionEfectivo();
            switch (estado) {
                case "pendiente" -> pendientes++;
                case "en_atencion" -> enAtencion++;
                case "atendida" -> atendidas++;
                case "descartada" -> descartadas++;
                default -> pendientes++;
            }
            if (a.getNivelEscalamientoEfectivo() > 0) {
                escaladas++;
            }
            if (a.isBloqueanteEfectivo()) {
                bloqueantesActivas++;
            }
            if (estaVencida(a, ahora)) {
                vencidas++;
            }
            totalRecordatorios += a.getRecordatoriosEnviadosEfectivo();
            if (a.getTiempoRespuestaSeg() != null) {
                sumRespuesta += a.getTiempoRespuestaSeg();
                cntRespuesta++;
            }
            if (a.getTiempoResolucionSeg() != null) {
                sumResolucion += a.getTiempoResolucionSeg();
                cntResolucion++;
            }
            String sev = a.getSeveridadEfectivaOrBase();
            if (sev != null && !sev.isBlank()) {
                porSeveridad.merge(sev.toLowerCase(Locale.ROOT), 1L, Long::sum);
            }
            if (a.getZona() != null && !a.getZona().isBlank()) {
                porZona.merge(a.getZona(), 1L, Long::sum);
            }
        }

        long totalValidas = Math.max(0L, todas.size() - descartadas);
        double tasaAtencionPct = totalValidas == 0L
                ? 100.0
                : Math.round((atendidas * 10000.0) / totalValidas) / 100.0;

        Map<String, Object> metricas = new LinkedHashMap<>();
        metricas.put("ts", ContratoConstantes.formatIso(ahora));
        metricas.put("total_alertas", todas.size());
        metricas.put("pendientes", pendientes);
        metricas.put("en_atencion", enAtencion);
        metricas.put("atendidas", atendidas);
        metricas.put("descartadas", descartadas);
        metricas.put("escaladas", escaladas);
        metricas.put("bloqueantes_activas", bloqueantesActivas);
        metricas.put("vencidas", vencidas);
        metricas.put("recordatorios_emitidos", totalRecordatorios);
        metricas.put("tasa_atencion_pct", tasaAtencionPct);
        metricas.put("tiempo_promedio_acuse_seg", cntRespuesta == 0 ? null : Math.round((double) sumRespuesta / cntRespuesta));
        metricas.put("tiempo_promedio_resolucion_seg", cntResolucion == 0 ? null : Math.round((double) sumResolucion / cntResolucion));
        metricas.put("por_severidad", porSeveridad);
        metricas.put("por_zona", porZona);
        return metricas;
    }

    public List<AlertaResponse> listarAlertas(String zona, String estadoAtencion, String rol, Boolean soloPendientes) {
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        String zonaNorm = normalizarFiltro(zona);
        String estadoNorm = normalizarFiltro(estadoAtencion);
        String rolNorm = normalizarFiltro(rol);

        if (zonaNorm != null && estadoNorm == null && rolNorm == null && !Boolean.TRUE.equals(soloPendientes)) {
            return alertaRepository.findTop50ByZonaOrderByTsDesc(zonaNorm).stream()
                    .map(a -> toResponse(a, ahora))
                    .toList();
        }
        if (zonaNorm == null && estadoNorm == null && rolNorm == null && !Boolean.TRUE.equals(soloPendientes)) {
            return alertaRepository.findTop50ByOrderByTsDesc().stream()
                    .map(a -> toResponse(a, ahora))
                    .toList();
        }

        List<AlertaEntity> base = zonaNorm != null
                ? alertaRepository.findTop50ByZonaOrderByTsDesc(zonaNorm)
                : alertaRepository.findTop50ByOrderByTsDesc();

        return base.stream()
                .filter(a -> !Boolean.TRUE.equals(soloPendientes) || a.isAbierta())
                .filter(a -> estadoNorm == null || estadoNorm.equalsIgnoreCase(a.getEstadoAtencionEfectivo()))
                .filter(a -> rolNorm == null || contieneDestinatario(a, rolNorm))
                .map(a -> toResponse(a, ahora))
                .toList();
    }

    public AlertaResponse toResponse(AlertaEntity entity) {
        return toResponse(entity, OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
    }

    public AlertaResponse toResponse(AlertaEntity entity, OffsetDateTime ahora) {
        String estadoAtencion = entity.getEstadoAtencionEfectivo();
        String severidadEfectiva = entity.getSeveridadEfectivaOrBase();
        boolean requiereAcuse = "pendiente".equals(estadoAtencion);
        long slaAcuse = properties.slaAcuseSegundosPara(severidadEfectiva);
        boolean vencida = estaVencida(entity, ahora);

        return new AlertaResponse(
                entity.getId(),
                "alerta",
                entity.getCodigo(),
                entity.getZona(),
                entity.getSeveridad(),
                entity.getTrack(),
                entity.getTrabajador(),
                entity.getRol(),
                entity.getMensaje(),
                parseDestinatarios(entity.getDestinatariosJson()),
                entity.isFalsoPositivo(),
                entity.getMotivoFalsoPositivo(),
                entity.getEscenaId(),
                ContratoConstantes.formatIso(entity.getTs()),
                estadoAtencion,
                severidadEfectiva,
                entity.getNivelEscalamientoEfectivo(),
                entity.getRecordatoriosEnviadosEfectivo(),
                entity.getDeteccionesRecurrentesEfectivas(),
                entity.isBloqueanteEfectivo(),
                requiereAcuse,
                slaAcuse,
                vencida,
                entity.getAcusadaPor(),
                entity.getRolAcuse(),
                ContratoConstantes.formatIso(entity.getAcuseTs()),
                entity.getTiempoRespuestaSeg(),
                entity.getNotaAcuse(),
                entity.getAtendidaPor(),
                entity.getRolAtencion(),
                entity.getAccionTomada(),
                entity.getCriterioRiesgo(),
                ContratoConstantes.formatIso(entity.getAtendidaTs()),
                entity.getTiempoResolucionSeg(),
                entity.getRecomendacionEscalamientoId()
        );
    }

    public void enviarAlertasPendientesASesion(String sessionId) {
        Optional<ObraWebSocketHandler.SesionFiltro> filtroOpt = webSocketHandler.obtenerFiltroSesion(sessionId);
        String rol = null;
        String zona = null;
        if (filtroOpt.isPresent()) {
            ObraWebSocketHandler.SesionFiltro filtro = filtroOpt.get();
            if (filtro.soloDestinatario() && filtro.rol() != null && !filtro.rol().isBlank()) {
                rol = filtro.rol();
            }
            if (filtro.zona() != null && !filtro.zona().isBlank()) {
                zona = filtro.zona();
            }
        }
        Map<String, Object> bandeja = obtenerBandejaPendientes(rol, zona, null, OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tipo", "alertas_pendientes");
        payload.putAll(bandeja);
        webSocketHandler.sendToSession(sessionId, payload);
    }

    private void procesarAcusePorWs(String sessionId, JsonNode root) {
        if (root == null) {
            return;
        }
        String alertaId = textOrNull(root, "alerta_id");
        if (alertaId == null || alertaId.isBlank()) {
            enviarErrorWs(sessionId, "alerta_id es obligatorio para acuse_alerta");
            return;
        }
        String rol = textOrNull(root, "rol");
        if (rol == null || rol.isBlank()) {
            rol = webSocketHandler.obtenerFiltroSesion(sessionId)
                    .map(ObraWebSocketHandler.SesionFiltro::rol)
                    .orElse(null);
        }
        String usuario = textOrNull(root, "usuario");
        String nota = textOrNull(root, "nota");
        String ts = textOrNull(root, "ts");

        try {
            AlertaResponse resp = acusarAlerta(alertaId.trim(), new AlertaAcuseRequest(usuario, rol, nota, ts));
            Map<String, Object> ack = new LinkedHashMap<>();
            ack.put("tipo", "acuse_alerta_ok");
            ack.put("alerta_id", resp.id());
            ack.put("estado_atencion", resp.estadoAtencion());
            ack.put("ts", ContratoConstantes.nowIso());
            webSocketHandler.sendToSession(sessionId, ack);
        } catch (Exception e) {
            enviarErrorWs(sessionId, e.getMessage());
        }
    }

    private void enviarErrorWs(String sessionId, String mensaje) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("tipo", "alerta_atencion_error");
        err.put("mensaje", mensaje);
        err.put("ts", ContratoConstantes.nowIso());
        webSocketHandler.sendToSession(sessionId, err);
    }

    private void emitirWsAtencion(
            String accion,
            AlertaEntity alerta,
            String usuario,
            String rol,
            String detalle,
            OffsetDateTime ts
    ) {
        Map<String, Object> ws = new LinkedHashMap<>();
        ws.put("tipo", "alerta_atencion");
        ws.put("accion", accion);
        ws.put("alerta_id", alerta.getId());
        ws.put("zona", alerta.getZona());
        ws.put("estado_atencion", alerta.getEstadoAtencionEfectivo());
        ws.put("severidad_efectiva", alerta.getSeveridadEfectivaOrBase());
        ws.put("nivel_escalamiento", alerta.getNivelEscalamientoEfectivo());
        ws.put("bloqueante", alerta.isBloqueanteEfectivo());
        ws.put("usuario", usuario);
        ws.put("rol", rol);
        if (detalle != null) {
            ws.put("detalle", detalle);
        }
        if (alerta.getCriterioRiesgo() != null) {
            ws.put("criterio_riesgo", alerta.getCriterioRiesgo());
        }
        ws.put("destinatarios", parseDestinatarios(alerta.getDestinatariosJson()));
        ws.put("ts", ContratoConstantes.formatIso(ts));
        webSocketHandler.broadcast(ws);
    }

    private boolean estaVencida(AlertaEntity alerta, OffsetDateTime ahora) {
        if (!alerta.isAbierta()) {
            return false;
        }
        String severidad = alerta.getSeveridadEfectivaOrBase();
        if ("pendiente".equals(alerta.getEstadoAtencionEfectivo())) {
            long sla = properties.slaAcuseSegundosPara(severidad);
            if (sla <= 0 || alerta.getTs() == null) {
                return false;
            }
            return Duration.between(alerta.getTs(), ahora).getSeconds() >= sla;
        }
        long slaRes = properties.slaResolucionSegundosPara(severidad);
        OffsetDateTime acuseTs = alerta.getAcuseTs();
        if (slaRes <= 0 || acuseTs == null) {
            return false;
        }
        return Duration.between(acuseTs, ahora).getSeconds() >= slaRes;
    }

    private String subirSeveridad(String severidad) {
        if (severidad == null) {
            return "media";
        }
        return switch (severidad.trim().toLowerCase(Locale.ROOT)) {
            case "baja" -> "media";
            case "media", "alta" -> "alta";
            default -> "alta";
        };
    }

    private int pesoSeveridad(String severidad) {
        if (severidad == null) {
            return 1;
        }
        return switch (severidad.trim().toLowerCase(Locale.ROOT)) {
            case "alta" -> 3;
            case "media" -> 2;
            case "baja" -> 1;
            default -> 0;
        };
    }

    private boolean contieneDestinatario(AlertaEntity alerta, String rolNorm) {
        for (String d : parseDestinatarios(alerta.getDestinatariosJson())) {
            if (rolNorm.equalsIgnoreCase(d)) {
                return true;
            }
        }
        return false;
    }

    private String validarRolObligatorio(String rolRaw) {
        if (rolRaw == null || rolRaw.isBlank()) {
            throw new EventoValidacionException(
                    "Rol obligatorio",
                    List.of(new ValidationFieldError(
                            "rol",
                            rolRaw,
                            "Valores permitidos: " + ContratoConstantes.ROLES_ATENCION_ALERTA
                    ))
            );
        }
        String normalizado = rolRaw.trim().toLowerCase(Locale.ROOT);
        if (!ContratoConstantes.ROLES_ATENCION_ALERTA.contains(normalizado)) {
            throw new EventoValidacionException(
                    "Rol invalido",
                    List.of(new ValidationFieldError(
                            "rol",
                            rolRaw,
                            "Valores permitidos: " + ContratoConstantes.ROLES_ATENCION_ALERTA
                    ))
            );
        }
        return normalizado;
    }

    private String validarUsuarioOpcional(String usuarioRaw, String fallback) {
        String normalizado = ContratoConstantes.normalizarEspacios(usuarioRaw);
        if (normalizado == null) {
            return fallback;
        }
        if (normalizado.length() > USUARIO_MAX_CARACTERES) {
            throw new EventoValidacionException(
                    "Usuario demasiado largo",
                    List.of(new ValidationFieldError(
                            "usuario",
                            usuarioRaw,
                            "Maximo " + USUARIO_MAX_CARACTERES + " caracteres"
                    ))
            );
        }
        if (ContratoConstantes.contieneRutChileno(normalizado)) {
            throw new EventoValidacionException(
                    "No se permiten datos personales (RUT) en usuario",
                    List.of(new ValidationFieldError(
                            "usuario",
                            "[redactado]",
                            "El campo usuario no puede contener un RUT chileno (Ley 19.628)"
                    ))
            );
        }
        return normalizado;
    }

    private String validarNotaOpcional(String notaRaw, boolean obligatoria) {
        if (obligatoria) {
            return validarTextoObligatorio(
                    notaRaw,
                    "nota",
                    properties.getAccionMinCaracteres(),
                    "Alerta escalada a nivel critico: debe indicar una nota de confirmacion consciente (minimo "
                            + properties.getAccionMinCaracteres() + " caracteres)"
            );
        }
        String normalizado = ContratoConstantes.normalizarEspacios(notaRaw);
        if (normalizado == null) {
            return null;
        }
        int maxLen = properties.getTextoMaxCaracteres();
        if (normalizado.length() > maxLen) {
            throw new EventoValidacionException(
                    "La nota excede el largo permitido",
                    List.of(new ValidationFieldError("nota", notaRaw, "Maximo " + maxLen + " caracteres"))
            );
        }
        if (ContratoConstantes.contieneRutChileno(normalizado)) {
            throw new EventoValidacionException(
                    "No se permiten datos personales (RUT) en la nota",
                    List.of(new ValidationFieldError(
                            "nota",
                            "[redactado]",
                            "La nota no puede contener un RUT chileno (Ley 19.628)"
                    ))
            );
        }
        return normalizado;
    }

    private String validarTextoObligatorio(String raw, String campo, int minLen, String mensajeError) {
        String normalizado = ContratoConstantes.normalizarEspacios(raw);
        int maxLen = properties.getTextoMaxCaracteres();
        if (normalizado == null || normalizado.length() < minLen) {
            throw new EventoValidacionException(
                    mensajeError,
                    List.of(new ValidationFieldError(campo, raw, mensajeError))
            );
        }
        if (normalizado.length() > maxLen) {
            throw new EventoValidacionException(
                    "El campo " + campo + " excede el largo permitido",
                    List.of(new ValidationFieldError(campo, raw, "Maximo " + maxLen + " caracteres"))
            );
        }
        if (ContratoConstantes.contieneRutChileno(normalizado)) {
            throw new EventoValidacionException(
                    "No se permiten datos personales (RUT) en " + campo,
                    List.of(new ValidationFieldError(
                            campo,
                            "[redactado]",
                            "El campo " + campo + " no puede contener un RUT chileno (Ley 19.628)"
                    ))
            );
        }
        return normalizado;
    }

    private String validarCriterioOpcional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (!ContratoConstantes.CRITERIOS_RIESGO_ALERTA.contains(norm)) {
            throw new EventoValidacionException(
                    "Criterio de riesgo invalido",
                    List.of(new ValidationFieldError(
                            "criterio_riesgo",
                            raw,
                            "Valores permitidos: " + ContratoConstantes.CRITERIOS_RIESGO_ALERTA
                    ))
            );
        }
        return norm;
    }

    private OffsetDateTime parseTsOOActual(String tsRaw) {
        if (tsRaw == null || tsRaw.isBlank()) {
            return OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        }
        try {
            return OffsetDateTime.parse(tsRaw.trim());
        } catch (DateTimeParseException ex) {
            throw new EventoValidacionException(
                    "Timestamp invalido",
                    List.of(new ValidationFieldError("ts", tsRaw, "Debe ser ISO-8601 con zona horaria"))
            );
        }
    }

    private void registrarHistorial(
            String alertaId,
            String accion,
            String estadoAnterior,
            String estadoNuevo,
            String usuario,
            String rol,
            int nivelEscalamiento,
            String detalle,
            OffsetDateTime ts
    ) {
        AlertaAtencionHistorialEntity h = new AlertaAtencionHistorialEntity();
        h.setAlertaId(alertaId);
        h.setAccion(accion);
        h.setEstadoAnterior(estadoAnterior);
        h.setEstadoNuevo(estadoNuevo);
        h.setUsuario(usuario);
        h.setRol(rol);
        h.setNivelEscalamiento(nivelEscalamiento);
        h.setDetalle(detalle);
        h.setTs(ts);
        historialRepository.save(h);
    }

    private String normalizarFiltro(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private String textOrNull(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        JsonNode val = node.get(field);
        return val != null && val.isString() ? val.asString() : null;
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

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.error("Error serializando objeto a JSON", e);
            return "[]";
        }
    }
}
