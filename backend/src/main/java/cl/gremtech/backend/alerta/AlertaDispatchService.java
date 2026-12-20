package cl.gremtech.backend.alerta;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AlertaDispatchService {

    private static final Logger log = LoggerFactory.getLogger(AlertaDispatchService.class);
    private static final Pattern ALERTA_ID_PATTERN = Pattern.compile("^A-(\\d+)$");
    private static final int MOTIVO_MIN_CARACTERES = 3;
    private static final int USUARIO_MAX_CARACTERES = 120;

    private final AlertaRepository alertaRepository;
    private final AlertaAtencionHistorialRepository historialRepository;
    private final AlertaAtencionProperties atencionProperties;
    private final ObraWebSocketHandler obraWebSocketHandler;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final long cooldownSegundos;
    private final long cooldownPersonaSegundos;

    /**
     * Condiciones de una persona que siguen ciertas mientras está a la vista. El seguimiento le cambia
     * el número (track) a la misma persona cada pocos segundos, así que para estas la clave no usa el
     * track sino el trabajador (si tiene QR) o solo la zona, con una espera más larga.
     */
    static final Set<String> CODIGOS_DE_PERSONA = Set.of(
            "SIN_CASCO", "SIN_CHALECO", "PERSONA_NO_IDENTIFICADA", "SIN_CONSENTIMIENTO", "CERCA_DE_PELIGRO");

    private final AtomicLong alertaSecuencia = new AtomicLong(0);
    private final Object idLock = new Object();
    private final ConcurrentHashMap<String, OffsetDateTime> cooldownCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> cooldownAlertIdCache = new ConcurrentHashMap<>();

    public AlertaDispatchService(
            AlertaRepository alertaRepository,
            AlertaAtencionHistorialRepository historialRepository,
            AlertaAtencionProperties atencionProperties,
            ObraWebSocketHandler obraWebSocketHandler,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            @Value("${gremtech.alertas.cooldown-segundos:30}") long cooldownSegundos,
            @Value("${gremtech.alertas.cooldown-persona-segundos:300}") long cooldownPersonaSegundos
    ) {
        this.alertaRepository = alertaRepository;
        this.historialRepository = historialRepository;
        this.atencionProperties = atencionProperties;
        this.obraWebSocketHandler = obraWebSocketHandler;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.cooldownSegundos = cooldownSegundos;
        this.cooldownPersonaSegundos = cooldownPersonaSegundos;
    }

    @PostConstruct
    void initSecuencia() {
        long maxNum = 0;
        long total = 0;
        for (AlertaEntity alerta : alertaRepository.findAll()) {
            total++;
            String id = alerta.getId();
            if (id == null) {
                continue;
            }
            Matcher matcher = ALERTA_ID_PATTERN.matcher(id.trim());
            if (matcher.matches()) {
                try {
                    long parsed = Long.parseLong(matcher.group(1));
                    if (parsed > maxNum) {
                        maxNum = parsed;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignorar IDs con sufijo fuera de rango
                }
            }
        }
        long inicial = Math.max(maxNum, total);
        alertaSecuencia.set(inicial);
        log.debug("Secuencia de alertas inicializada en {} (maxId={}, total={})", inicial, maxNum, total);
    }

    public Optional<Map<String, Object>> emitirAlertaSiCorresponde(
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
        Optional<Map<String, Object>> emitida = emitirAlertaSiCorresponde(
                codigo,
                zona,
                severidad,
                track,
                trabajador,
                rol,
                mensaje,
                destinatarios,
                ts
        );
        if (emitida.isPresent() && destino != null) {
            destino.add(emitida.get());
        }
        return emitida;
    }

    public Optional<Map<String, Object>> emitirAlertaSiCorresponde(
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
        return emitirInterno(codigo, zona, severidad, track, trabajador, rol, mensaje, destinatarios, ts, null);
    }

    /**
     * Alerta PELIGRO_EN_PASO que nace de una escena (contrato v1.3). Lleva `escena_id` para abrir la simulación.
     * Respeta el mismo cooldown por zona y código que las demás alertas: si está en cooldown devuelve vacío.
     */
    public Optional<Map<String, Object>> emitirAlertaDeEscena(
            String zona,
            String escenaId,
            String mensaje,
            OffsetDateTime ts
    ) {
        return emitirInterno(
                "PELIGRO_EN_PASO",
                zona,
                "media",
                null,
                null,
                null,
                mensaje,
                List.of("supervisor", "prevencionista"),
                ts,
                escenaId
        );
    }

    /** Marca la alerta como falso positivo (lo usan `/api/alertas/{id}/falso-positivo` y `PATCH /api/escenas/{id}`). */
    public AlertaEntity marcarFalsoPositivo(String id, String motivo) {
        return marcarFalsoPositivo(id, motivo, null, null);
    }

    public AlertaEntity marcarFalsoPositivo(String id, String motivo, String usuario, String rol) {
        String motivoNormalizado = validarMotivoFalsoPositivo(motivo);
        String rolNormalizado = validarRolOpcional(rol);
        String usuarioNormalizado = validarUsuarioOpcional(usuario, rolNormalizado != null ? rolNormalizado : "supervisor");

        AlertaEntity entity = alertaRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Alerta no encontrada: " + id));

        String estadoAnterior = entity.getEstadoAtencionEfectivo();
        entity.setFalsoPositivo(true);
        entity.setMotivoFalsoPositivo(motivoNormalizado);
        entity.setEstadoAtencion("descartada");
        entity.setBloqueante(false);
        AlertaEntity guardada = alertaRepository.save(entity);

        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        registrarHistorial(
                guardada.getId(),
                "DESCARTADA",
                estadoAnterior,
                "descartada",
                usuarioNormalizado,
                rolNormalizado,
                guardada.getNivelEscalamientoEfectivo(),
                motivoNormalizado,
                ahora
        );

        Map<String, Object> wsPayload = new LinkedHashMap<>();
        wsPayload.put("tipo", "alerta_atencion");
        wsPayload.put("accion", "descartada");
        wsPayload.put("alerta_id", guardada.getId());
        wsPayload.put("zona", guardada.getZona());
        wsPayload.put("estado_atencion", "descartada");
        wsPayload.put("bloqueante", false);
        wsPayload.put("falso_positivo", true);
        wsPayload.put("motivo_falso_positivo", motivoNormalizado);
        wsPayload.put("usuario", usuarioNormalizado);
        if (rolNormalizado != null) {
            wsPayload.put("rol", rolNormalizado);
        }
        wsPayload.put("destinatarios", parseDestinatarios(guardada.getDestinatariosJson()));
        wsPayload.put("ts", ContratoConstantes.formatIso(ahora));
        obraWebSocketHandler.broadcast(wsPayload);

        return guardada;
    }

    /**
     * Limpia el cooldown de una alerta ya atendida para que una reincidencia posterior notifique de inmediato.
     */
    public void limpiarCooldownDeAlerta(AlertaEntity alerta) {
        if (alerta == null) {
            return;
        }
        String key = calcularClaveCooldown(
                alerta.getZona(),
                alerta.getCodigo(),
                alerta.getTrack(),
                alerta.getTrabajador()
        );
        cooldownCache.remove(key);
        cooldownAlertIdCache.remove(key, alerta.getId());
        cooldownAlertIdCache.entrySet().removeIf(entry -> alerta.getId().equals(entry.getValue()));
    }

    private Optional<Map<String, Object>> emitirInterno(
            String codigo,
            String zona,
            String severidad,
            Integer track,
            String trabajador,
            String rol,
            String mensaje,
            List<String> destinatarios,
            OffsetDateTime ts,
            String escenaId
    ) {
        OffsetDateTime tsEfectivo = ts != null ? ts : OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        String key = calcularClaveCooldown(zona, codigo, track, trabajador);
        if (enCooldown(key, codigo, tsEfectivo)) {
            registrarRecurrenciaEnAlertaAbierta(key, tsEfectivo);
            return Optional.empty();
        }

        List<String> destinatariosEfectivos = destinatarios == null
                ? List.of()
                : new ArrayList<>(destinatarios);

        boolean bloqueanteInicial = "alta".equalsIgnoreCase(severidad);
        AlertaEntity alerta = new AlertaEntity();
        alerta.setCodigo(codigo);
        alerta.setZona(zona);
        alerta.setSeveridad(severidad);
        alerta.setSeveridadEfectiva(severidad);
        alerta.setNivelEscalamiento(0);
        alerta.setRecordatoriosEnviados(0);
        alerta.setDeteccionesRecurrentes(1);
        alerta.setBloqueante(bloqueanteInicial);
        alerta.setEstadoAtencion("pendiente");
        alerta.setUltimaDeteccionTs(tsEfectivo);
        alerta.setTrack(track);
        alerta.setTrabajador(trabajador != null && !trabajador.isBlank() ? trabajador : null);
        alerta.setRol(rol != null && !rol.isBlank() ? rol : null);
        alerta.setMensaje(mensaje);
        alerta.setDestinatariosJson(toJson(destinatariosEfectivos));
        alerta.setFalsoPositivo(false);
        alerta.setEscenaId(escenaId);
        alerta.setTs(tsEfectivo);

        AlertaEntity guardada;
        synchronized (idLock) {
            String id = generarSiguienteAlertaId();
            alerta.setId(id);
            guardada = alertaRepository.save(alerta);
        }
        cooldownAlertIdCache.put(key, guardada.getId());

        registrarHistorial(
                guardada.getId(),
                "EMITIDA",
                null,
                "pendiente",
                "sistema",
                null,
                0,
                mensaje,
                tsEfectivo
        );
        meterRegistry.counter("gremtech.alertas.emitidas").increment();

        Map<String, Object> wsPayload = buildWsAlertaPayload(guardada, destinatariosEfectivos);
        obraWebSocketHandler.broadcast(wsPayload);
        return Optional.of(wsPayload);
    }

    private void registrarRecurrenciaEnAlertaAbierta(String key, OffsetDateTime tsEfectivo) {
        String alertaId = cooldownAlertIdCache.get(key);
        if (alertaId == null) {
            return;
        }
        alertaRepository.findById(alertaId).ifPresent(abierta -> {
            if (!abierta.isAbierta()) {
                return;
            }
            abierta.setDeteccionesRecurrentes(abierta.getDeteccionesRecurrentesEfectivas() + 1);
            abierta.setUltimaDeteccionTs(tsEfectivo);
            alertaRepository.save(abierta);
        });
    }

    private String calcularClaveCooldown(String zona, String codigo, Integer track, String trabajador) {
        boolean dePersona = CODIGOS_DE_PERSONA.contains(codigo);
        String quien;
        if (dePersona) {
            quien = trabajador != null && !trabajador.isBlank() ? trabajador.trim() : "zona";
        } else {
            quien = track != null ? String.valueOf(track) : "zona";
        }
        return zona + "|" + codigo + "|" + quien;
    }

    private boolean enCooldown(String key, String codigo, OffsetDateTime ts) {
        boolean dePersona = CODIGOS_DE_PERSONA.contains(codigo);
        long espera = dePersona ? cooldownPersonaSegundos : cooldownSegundos;
        if (espera <= 0) {
            return false;
        }
        AtomicBoolean bloqueada = new AtomicBoolean(false);
        cooldownCache.compute(key, (k, anterior) -> {
            if (anterior != null) {
                long diff = Duration.between(anterior, ts).getSeconds();
                if (diff >= 0 && diff < espera) {
                    bloqueada.set(true);
                    return anterior;
                }
            }
            return ts;
        });
        return bloqueada.get();
    }

    private String validarMotivoFalsoPositivo(String motivo) {
        String normalizado = ContratoConstantes.normalizarEspacios(motivo);
        int maxLen = atencionProperties.getTextoMaxCaracteres();
        if (normalizado == null || normalizado.length() < MOTIVO_MIN_CARACTERES) {
            throw new EventoValidacionException(
                    "Motivo obligatorio para descartar una alerta como falso positivo",
                    List.of(new ValidationFieldError(
                            "motivo",
                            motivo,
                            "Debe indicar un motivo de al menos " + MOTIVO_MIN_CARACTERES + " caracteres"
                    ))
            );
        }
        if (normalizado.length() > maxLen) {
            throw new EventoValidacionException(
                    "El motivo excede el largo permitido",
                    List.of(new ValidationFieldError(
                            "motivo",
                            motivo,
                            "Maximo " + maxLen + " caracteres"
                    ))
            );
        }
        if (ContratoConstantes.contieneRutChileno(normalizado)) {
            throw new EventoValidacionException(
                    "No se permiten datos personales (RUT) en el motivo",
                    List.of(new ValidationFieldError(
                            "motivo",
                            "[redactado]",
                            "El motivo no puede contener un RUT chileno (Ley 19.628)"
                    ))
            );
        }
        return normalizado;
    }

    private String validarRolOpcional(String rol) {
        if (rol == null || rol.isBlank()) {
            return null;
        }
        String normalizado = rol.trim().toLowerCase(Locale.ROOT);
        if (!ContratoConstantes.ROLES_ATENCION_ALERTA.contains(normalizado)) {
            throw new EventoValidacionException(
                    "Rol invalido",
                    List.of(new ValidationFieldError(
                            "rol",
                            rol,
                            "Valores permitidos: " + ContratoConstantes.ROLES_ATENCION_ALERTA
                    ))
            );
        }
        return normalizado;
    }

    private String validarUsuarioOpcional(String usuario, String defaultValue) {
        String normalizado = ContratoConstantes.normalizarEspacios(usuario);
        if (normalizado == null) {
            return defaultValue;
        }
        if (normalizado.length() > USUARIO_MAX_CARACTERES) {
            throw new EventoValidacionException(
                    "Usuario demasiado largo",
                    List.of(new ValidationFieldError(
                            "usuario",
                            usuario,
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
        if (alerta.getEscenaId() != null && !alerta.getEscenaId().isBlank()) {
            map.put("escena_id", alerta.getEscenaId());
        }
        map.put("ts", ContratoConstantes.formatIso(alerta.getTs()));
        map.put("estado_atencion", alerta.getEstadoAtencionEfectivo());
        map.put("severidad_efectiva", alerta.getSeveridadEfectivaOrBase());
        map.put("nivel_escalamiento", alerta.getNivelEscalamientoEfectivo());
        map.put("bloqueante", alerta.isBloqueanteEfectivo());
        map.put("requiere_acuse", true);
        map.put("sla_acuse_segundos", atencionProperties.slaAcuseSegundosPara(alerta.getSeveridadEfectivaOrBase()));
        return map;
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
