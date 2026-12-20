package cl.gremtech.backend.alerta;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import cl.gremtech.backend.seguridad.SanitizadorTextoExterno;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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

    private final AlertaRepository alertaRepository;
    private final ObraWebSocketHandler obraWebSocketHandler;
    private final ObjectMapper objectMapper;
    private final EmpresaRegistryService empresaRegistryService;
    private final SanitizadorTextoExterno sanitizadorTextoExterno;
    private final PlanAccionService planAccionService;
    private final long cooldownSegundos;
    private final long cooldownPersonaSegundos;

    /**
     * Condiciones de una persona que siguen ciertas mientras está a la vista. El seguimiento le cambia
     * el número (track) a la misma persona cada pocos segundos, así que para estas la clave no usa el
     * track sino el trabajador (si tiene QR) o solo la zona, con una espera más larga.
     */
    static final Set<String> CODIGOS_DE_PERSONA = Set.of(
            "SIN_CASCO",
            "SIN_CHALECO",
            "EPP_FALTANTE",
            "PERSONA_NO_IDENTIFICADA",
            "SIN_CONSENTIMIENTO",
            "CERCA_DE_PELIGRO"
    );

    private final ConcurrentHashMap<String, AtomicLong> secuenciasPorEmpresa = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> locksPorEmpresa = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, OffsetDateTime> cooldownCache = new ConcurrentHashMap<>();

    @Autowired
    public AlertaDispatchService(
            AlertaRepository alertaRepository,
            ObraWebSocketHandler obraWebSocketHandler,
            ObjectMapper objectMapper,
            EmpresaRegistryService empresaRegistryService,
            SanitizadorTextoExterno sanitizadorTextoExterno,
            PlanAccionService planAccionService,
            @Value("${gremtech.alertas.cooldown-segundos:30}") long cooldownSegundos,
            @Value("${gremtech.alertas.cooldown-persona-segundos:300}") long cooldownPersonaSegundos
    ) {
        this.alertaRepository = alertaRepository;
        this.obraWebSocketHandler = obraWebSocketHandler;
        this.objectMapper = objectMapper;
        this.empresaRegistryService = empresaRegistryService;
        this.sanitizadorTextoExterno = sanitizadorTextoExterno;
        this.planAccionService = planAccionService;
        this.cooldownSegundos = cooldownSegundos;
        this.cooldownPersonaSegundos = cooldownPersonaSegundos;
    }

    @PostConstruct
    void initSecuencia() {
        for (TenantInfo tenant : empresaRegistryService.listarEmpresas()) {
            TenantContext.runWithTenant(tenant, () -> {
                AtomicLong secuencia = calcularSecuenciaActual(tenant.empresaId());
                secuenciasPorEmpresa.put(tenant.empresaId(), secuencia);
            });
        }
    }

    private AtomicLong calcularSecuenciaActual(String empresaId) {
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
        log.debug(
                "Secuencia de alertas inicializada para empresa {} en {} (maxId={}, total={})",
                empresaId,
                inicial,
                maxNum,
                total
        );
        return new AtomicLong(inicial);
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
        return emitirInterno(codigo, zona, severidad, track, trabajador, rol, mensaje, destinatarios, ts, null, null);
    }

    public Optional<Map<String, Object>> emitirAlertaEppFaltante(
            List<Map<String, Object>> destino,
            String zona,
            String severidad,
            Integer track,
            String trabajador,
            String rol,
            List<String> faltantes,
            String mensaje,
            List<String> destinatarios,
            OffsetDateTime ts
    ) {
        List<String> faltantesCopia = faltantes == null ? List.of() : List.copyOf(faltantes);
        Optional<Map<String, Object>> emitida = emitirInterno(
                "EPP_FALTANTE",
                zona,
                severidad,
                track,
                trabajador,
                rol,
                mensaje,
                destinatarios,
                ts,
                null,
                faltantesCopia
        );
        if (emitida.isPresent() && destino != null) {
            destino.add(emitida.get());
        }
        return emitida;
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
                escenaId,
                null
        );
    }

    /** Marca la alerta como falso positivo (lo usan `/api/alertas/{id}/falso-positivo` y `PATCH /api/escenas/{id}`). */
    public AlertaEntity marcarFalsoPositivo(String id, String motivo) {
        sanitizadorTextoExterno.validarLargoMaximo("motivo", motivo, sanitizadorTextoExterno.getMaxLargoMotivo());
        AlertaEntity entity = alertaRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Alerta no encontrada: " + id));
        entity.setFalsoPositivo(true);
        if (motivo != null && !motivo.isBlank()) {
            entity.setMotivoFalsoPositivo(motivo.trim());
        }
        return alertaRepository.save(entity);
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
            String escenaId,
            List<String> faltantes
    ) {
        String empresaId = empresaRegistryService.obtenerTenantActual().empresaId();
        OffsetDateTime tsEfectivo = ts != null ? ts : OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        if (enCooldown(empresaId, zona, codigo, track, trabajador, tsEfectivo)) {
            return Optional.empty();
        }

        List<String> destinatariosEfectivos = destinatarios == null
                ? List.of()
                : new ArrayList<>(destinatarios);
        List<String> faltantesEfectivos = (faltantes == null || faltantes.isEmpty())
                ? null
                : List.copyOf(faltantes);

        AlertaEntity alerta = new AlertaEntity();
        alerta.setCodigo(codigo);
        alerta.setZona(zona);
        alerta.setSeveridad(severidad);
        alerta.setTrack(track);
        alerta.setTrabajador(trabajador != null && !trabajador.isBlank() ? trabajador : null);
        alerta.setRol(rol != null && !rol.isBlank() ? rol : null);
        alerta.setMensaje(mensaje);
        alerta.setDestinatariosJson(toJson(destinatariosEfectivos));
        alerta.setFalsoPositivo(false);
        alerta.setEscenaId(escenaId);
        alerta.setFaltantesJson(faltantesEfectivos != null ? toJson(faltantesEfectivos) : null);
        alerta.setTs(tsEfectivo);
        alerta.setPlanAccionJson(toJson(planAccionService.plan(codigo, severidad, faltantesEfectivos)));

        Object empresaLock = locksPorEmpresa.computeIfAbsent(empresaId, k -> new Object());
        AlertaEntity guardada;
        synchronized (empresaLock) {
            String id = generarSiguienteAlertaId(empresaId);
            alerta.setId(id);
            guardada = alertaRepository.save(alerta);
        }

        Map<String, Object> wsPayload = buildWsAlertaPayload(guardada, destinatariosEfectivos, faltantesEfectivos);
        log.info("Alerta {} {} en {} ({})", guardada.getId(), codigo, zona, severidad);
        obraWebSocketHandler.broadcast(wsPayload);
        return Optional.of(wsPayload);
    }

    /**
     * Una alerta es única mientras dure la situación: si la misma (empresa, zona, código y persona)
     * se sigue viendo, se renueva el "visto por última vez" y no se crea otra. Solo vuelve a avisar
     * cuando la situación dejó de verse durante toda la espera (5 min para personas, 30 s el resto)
     * y reaparece. Antes la espera contaba desde la primera alerta, y una condición que seguía a la
     * vista (alguien sin casco toda la tarde) volvía a avisar cada 5 minutos.
     */
    private boolean enCooldown(
            String empresaId,
            String zona,
            String codigo,
            Integer track,
            String trabajador,
            OffsetDateTime ts
    ) {
        boolean dePersona = CODIGOS_DE_PERSONA.contains(codigo);
        long espera = dePersona ? cooldownPersonaSegundos : cooldownSegundos;
        if (espera <= 0) {
            return false;
        }
        String quien;
        if (dePersona) {
            quien = trabajador != null && !trabajador.isBlank() ? trabajador.trim() : "zona";
        } else {
            quien = track != null ? String.valueOf(track) : "zona";
        }
        String key = empresaId + "|" + zona + "|" + codigo + "|" + quien;
        AtomicBoolean bloqueada = new AtomicBoolean(false);
        cooldownCache.compute(key, (k, anterior) -> {
            if (anterior != null) {
                long diff = Duration.between(anterior, ts).getSeconds();
                if (diff >= 0 && diff < espera) {
                    bloqueada.set(true);
                    return ts;
                }
                if (diff < 0) {
                    // Evento atrasado de una situación ya avisada: no es nueva, se conserva la última vista.
                    bloqueada.set(Duration.between(ts, anterior).getSeconds() < espera);
                    return anterior;
                }
            }
            return ts;
        });
        return bloqueada.get();
    }

    private String generarSiguienteAlertaId(String empresaId) {
        AtomicLong secuencia = secuenciasPorEmpresa.computeIfAbsent(empresaId, this::calcularSecuenciaActual);
        String id;
        do {
            long num = secuencia.incrementAndGet();
            id = String.format("A-%04d", num);
        } while (alertaRepository.existsById(id));
        return id;
    }

    private Map<String, Object> buildWsAlertaPayload(
            AlertaEntity alerta,
            List<String> destinatarios,
            List<String> faltantes
    ) {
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
        if (faltantes != null && !faltantes.isEmpty()) {
            map.put("faltantes", faltantes);
        }
        map.put("mensaje", alerta.getMensaje());
        map.put("destinatarios", destinatarios);
        if (alerta.getEscenaId() != null && !alerta.getEscenaId().isBlank()) {
            map.put("escena_id", alerta.getEscenaId());
        }
        map.put("ts", ContratoConstantes.formatIso(alerta.getTs()));
        Map<String, Object> plan = leerPlan(alerta.getPlanAccionJson());
        if (plan != null) {
            map.put("plan_accion", plan);
        }
        return map;
    }

    private Map<String, Object> leerPlan(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return null;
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
