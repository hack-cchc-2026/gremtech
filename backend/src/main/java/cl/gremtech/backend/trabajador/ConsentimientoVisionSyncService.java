package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

@Service
public class ConsentimientoVisionSyncService {

    private static final String CAMARA_DESCONOCIDA = "desconocida";
    private static final String DEFAULT_EMPRESA_ID = "EMP-01";

    private final ObjectProvider<EmpresaRegistryService> empresaRegistryServiceProvider;
    private final ConcurrentHashMap<String, TenantVisionSyncState> estadosPorEmpresa = new ConcurrentHashMap<>();

    private final Counter cambiosCounter;
    private final Counter pollsCounter;
    private final Counter notModifiedCounter;
    private final Counter consultasQrCounter;

    @Value("${gremtech.vision.poll-timeout-segundos:25}")
    private long pollTimeoutSegundos = 25;

    public ConsentimientoVisionSyncService(ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(meterRegistryProvider, null);
    }

    @Autowired
    public ConsentimientoVisionSyncService(
            ObjectProvider<MeterRegistry> meterRegistryProvider,
            ObjectProvider<EmpresaRegistryService> empresaRegistryServiceProvider
    ) {
        this.empresaRegistryServiceProvider = empresaRegistryServiceProvider;
        MeterRegistry registry = meterRegistryProvider == null ? null : meterRegistryProvider.getIfAvailable();
        if (registry != null) {
            this.cambiosCounter = Counter.builder("gremtech.consentimientos.cambios")
                    .description("Cambios de estado de consentimientos de trabajadores")
                    .register(registry);
            this.pollsCounter = Counter.builder("gremtech.vision.polls")
                    .description("Consultas de sincronizacion de consentimientos desde vision")
                    .register(registry);
            this.notModifiedCounter = Counter.builder("gremtech.vision.polls.not_modified")
                    .description("Respuestas 304 Not Modified en polling de consentimientos")
                    .register(registry);
            this.consultasQrCounter = Counter.builder("gremtech.vision.qr.consultas")
                    .description("Consultas individuales o por lote al endpoint de QR")
                    .register(registry);
        } else {
            this.cambiosCounter = null;
            this.pollsCounter = null;
            this.notModifiedCounter = null;
            this.consultasQrCounter = null;
        }
    }

    public long registrarCambio(String accion, String trabajadorId) {
        TenantVisionSyncState tenantState = estadoActual();
        long nuevaVersion = tenantState.versionActual.incrementAndGet();
        tenantState.ultimoCambioTs = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        tenantState.ultimoCambioAccion = accion;
        tenantState.ultimoCambioTrabajador = trabajadorId;
        incrementar(cambiosCounter);
        return nuevaVersion;
    }

    public long registrarPoll(String camara) {
        return registrarPollInterno(camara, false);
    }

    public long registrarNotModified(String camara) {
        return registrarPollInterno(camara, true);
    }

    public void registrarConsultaQr(String camara) {
        TenantVisionSyncState tenantState = estadoActual();
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        tenantState.totalConsultasQr.incrementAndGet();
        CamaraSyncState state = tenantState.camaras.computeIfAbsent(normalizarCamara(camara), CamaraSyncState::new);
        state.totalConsultasQr.incrementAndGet();
        state.ultimaConsultaQrTs = ahora;
        incrementar(consultasQrCounter);
    }

    public long getVersionActual() {
        return estadoActual().versionActual.get();
    }

    public int getCamarasActivas() {
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        return contarCamarasActivas(estadoActual(), ahora);
    }

    public String generarEtag(long version, List<String> codigos) {
        return generarEtag(version, codigos, false);
    }

    public String generarEtag(long version, List<String> codigos, boolean incluirDetalle) {
        String joined = codigos == null ? "" : codigos.stream()
                .filter(Objects::nonNull)
                .sorted()
                .collect(Collectors.joining(","));
        String hashHex = sha256HexPrefix(joined, 12);
        return incluirDetalle
                ? "\"c-" + version + "-d-" + hashHex + "\""
                : "\"c-" + version + "-" + hashHex + "\"";
    }

    public boolean coincideIfNoneMatch(String ifNoneMatchHeader, String etagActual) {
        if (ifNoneMatchHeader == null || ifNoneMatchHeader.isBlank()
                || etagActual == null || etagActual.isBlank()) {
            return false;
        }
        String actualNormalizado = quitarPrefijoDebil(etagActual.trim());
        String[] candidatos = ifNoneMatchHeader.split(",");
        for (String candidato : candidatos) {
            String token = candidato.trim();
            if (token.isEmpty()) {
                continue;
            }
            if ("*".equals(token)) {
                return true;
            }
            if (quitarPrefijoDebil(token).equals(actualNormalizado)) {
                return true;
            }
        }
        return false;
    }

    public Map<String, Object> obtenerEstadoVision(
            long totalRegistrados,
            long totalVigentes,
            long totalRevocados
    ) {
        return obtenerEstadoVision(totalRegistrados, totalVigentes, totalRevocados, 0L);
    }

    public Map<String, Object> obtenerEstadoVision(
            long totalRegistrados,
            long totalVigentes,
            long totalRevocados,
            long totalExpirados
    ) {
        TenantVisionSyncState tenantState = estadoActual();
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        OffsetDateTime pollTs = tenantState.ultimoPollTs;
        long version = tenantState.versionActual.get();
        long servida = tenantState.ultimaVersionServida.get();
        Long segundosDesdeUltimoPoll = pollTs == null
                ? null
                : Math.max(0L, Duration.between(pollTs, ahora).getSeconds());
        boolean sincronizado = pollTs != null && servida >= version;
        boolean visionActiva = segundosDesdeUltimoPoll != null && segundosDesdeUltimoPoll <= pollTimeoutSegundos;

        List<Map<String, Object>> camarasLista = tenantState.camaras.values().stream()
                .sorted(Comparator.comparing(state -> state.camara))
                .map(state -> toCamaraMap(state, ahora, version))
                .toList();
        int camarasActivas = contarCamarasActivas(tenantState, ahora);

        Map<String, Object> estado = new LinkedHashMap<>();
        estado.put("ts", ContratoConstantes.formatIso(ahora));
        estado.put("version_actual", version);
        estado.put("ultima_version_servida", servida);
        estado.put("sincronizado", sincronizado);
        estado.put("vision_activa", visionActiva);
        estado.put("ultimo_poll_ts", ContratoConstantes.formatIso(pollTs));
        estado.put("segundos_desde_ultimo_poll", segundosDesdeUltimoPoll);
        estado.put("ultima_camara_poll", tenantState.ultimaCamaraPoll);
        estado.put("total_polls", tenantState.totalPolls.get());
        estado.put("total_not_modified", tenantState.totalNotModified.get());
        estado.put("total_consultas_qr", tenantState.totalConsultasQr.get());
        estado.put("camaras_activas", camarasActivas);
        estado.put("camaras", camarasLista);
        estado.put("ultimo_cambio_ts", ContratoConstantes.formatIso(tenantState.ultimoCambioTs));
        estado.put("ultimo_cambio_accion", tenantState.ultimoCambioAccion);
        estado.put("ultimo_cambio_trabajador", tenantState.ultimoCambioTrabajador);
        estado.put("total_trabajadores", totalRegistrados);
        estado.put("consentimientos_vigentes", totalVigentes);
        estado.put("consentimientos_revocados", totalRevocados);
        estado.put("consentimientos_expirados", totalExpirados);
        estado.put("trabajadores_pendientes", Math.max(0L, totalRegistrados - totalVigentes - totalRevocados));
        estado.put("poll_timeout_segundos", pollTimeoutSegundos);
        return estado;
    }

    private long registrarPollInterno(String camara, boolean notModified) {
        TenantVisionSyncState tenantState = estadoActual();
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        tenantState.totalPolls.incrementAndGet();
        if (notModified) {
            tenantState.totalNotModified.incrementAndGet();
        }
        long version = tenantState.versionActual.get();
        tenantState.ultimaVersionServida.accumulateAndGet(version, Math::max);
        tenantState.ultimoPollTs = ahora;
        if (camara != null && !camara.isBlank()) {
            tenantState.ultimaCamaraPoll = camara.trim();
        }

        CamaraSyncState state = tenantState.camaras.computeIfAbsent(normalizarCamara(camara), CamaraSyncState::new);
        state.totalPolls.incrementAndGet();
        if (notModified) {
            state.totalNotModified.incrementAndGet();
        }
        state.ultimoPollTs = ahora;
        state.ultimaVersionServida.accumulateAndGet(version, Math::max);

        incrementar(pollsCounter);
        if (notModified) {
            incrementar(notModifiedCounter);
        }
        return version;
    }

    private int contarCamarasActivas(TenantVisionSyncState tenantState, OffsetDateTime ahora) {
        int activas = 0;
        for (CamaraSyncState state : tenantState.camaras.values()) {
            if (esCamaraActiva(state, ahora)) {
                activas++;
            }
        }
        return activas;
    }

    private TenantVisionSyncState estadoActual() {
        String empresaId = resolverEmpresaIdActual();
        return estadosPorEmpresa.computeIfAbsent(empresaId, k -> new TenantVisionSyncState());
    }

    private String resolverEmpresaIdActual() {
        TenantInfo actual = TenantContext.get();
        if (actual != null && actual.empresaId() != null && !actual.empresaId().isBlank()) {
            return actual.empresaId().trim().toUpperCase(Locale.ROOT);
        }
        EmpresaRegistryService registry = empresaRegistryServiceProvider == null
                ? null
                : empresaRegistryServiceProvider.getIfAvailable();
        if (registry != null) {
            return registry.obtenerTenantActual().empresaId();
        }
        return DEFAULT_EMPRESA_ID;
    }

    private boolean esCamaraActiva(CamaraSyncState state, OffsetDateTime ahora) {
        OffsetDateTime ultimaActividad = masReciente(state.ultimoPollTs, state.ultimaConsultaQrTs);
        if (ultimaActividad == null) {
            return false;
        }
        long segundos = Math.max(0L, Duration.between(ultimaActividad, ahora).getSeconds());
        return segundos <= pollTimeoutSegundos;
    }

    private Map<String, Object> toCamaraMap(CamaraSyncState state, OffsetDateTime ahora, long versionActualSnapshot) {
        OffsetDateTime pollTs = state.ultimoPollTs;
        Long segundosDesdeUltimoPoll = pollTs == null
                ? null
                : Math.max(0L, Duration.between(pollTs, ahora).getSeconds());
        long versionCamara = state.ultimaVersionServida.get();
        boolean sincronizada = pollTs != null && versionCamara >= versionActualSnapshot;

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("camara", state.camara);
        map.put("activa", esCamaraActiva(state, ahora));
        map.put("sincronizada", sincronizada);
        map.put("ultimo_poll_ts", ContratoConstantes.formatIso(pollTs));
        map.put("segundos_desde_ultimo_poll", segundosDesdeUltimoPoll);
        map.put("ultima_version_servida", versionCamara);
        map.put("total_polls", state.totalPolls.get());
        map.put("total_not_modified", state.totalNotModified.get());
        map.put("ultima_consulta_qr_ts", ContratoConstantes.formatIso(state.ultimaConsultaQrTs));
        map.put("total_consultas_qr", state.totalConsultasQr.get());
        return map;
    }

    private OffsetDateTime masReciente(OffsetDateTime a, OffsetDateTime b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isAfter(b) ? a : b;
    }

    private String normalizarCamara(String camara) {
        if (camara == null || camara.isBlank()) {
            return CAMARA_DESCONOCIDA;
        }
        return camara.trim();
    }

    private String quitarPrefijoDebil(String etag) {
        return etag.startsWith("W/") ? etag.substring(2).trim() : etag;
    }

    private void incrementar(Counter counter) {
        if (counter != null) {
            counter.increment();
        }
    }

    private String sha256HexPrefix(String content, int length) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, length);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible", ex);
        }
    }

    private static final class TenantVisionSyncState {
        private final AtomicLong versionActual = new AtomicLong(1);
        private final AtomicLong ultimaVersionServida = new AtomicLong(0);
        private final AtomicLong totalPolls = new AtomicLong(0);
        private final AtomicLong totalNotModified = new AtomicLong(0);
        private final AtomicLong totalConsultasQr = new AtomicLong(0);
        private final ConcurrentHashMap<String, CamaraSyncState> camaras = new ConcurrentHashMap<>();

        private volatile OffsetDateTime ultimoPollTs;
        private volatile String ultimaCamaraPoll;
        private volatile OffsetDateTime ultimoCambioTs;
        private volatile String ultimoCambioAccion;
        private volatile String ultimoCambioTrabajador;
    }

    private static final class CamaraSyncState {
        private final String camara;
        private volatile OffsetDateTime ultimoPollTs;
        private final AtomicLong ultimaVersionServida = new AtomicLong(0);
        private final AtomicLong totalPolls = new AtomicLong(0);
        private final AtomicLong totalNotModified = new AtomicLong(0);
        private volatile OffsetDateTime ultimaConsultaQrTs;
        private final AtomicLong totalConsultasQr = new AtomicLong(0);

        private CamaraSyncState(String camara) {
            this.camara = camara;
        }
    }
}
