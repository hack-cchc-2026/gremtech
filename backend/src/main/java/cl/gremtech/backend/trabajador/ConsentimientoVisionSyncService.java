package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

@Service
public class ConsentimientoVisionSyncService {

    private final AtomicLong versionActual = new AtomicLong(1);
    private final AtomicLong ultimaVersionServida = new AtomicLong(0);
    private final AtomicLong totalPolls = new AtomicLong(0);

    private volatile OffsetDateTime ultimoPollTs;
    private volatile String ultimaCamaraPoll;
    private volatile OffsetDateTime ultimoCambioTs;
    private volatile String ultimoCambioAccion;
    private volatile String ultimoCambioTrabajador;

    @Value("${gremtech.vision.poll-timeout-segundos:25}")
    private long pollTimeoutSegundos = 25;

    public long registrarCambio(String accion, String trabajadorId) {
        long nuevaVersion = versionActual.incrementAndGet();
        ultimoCambioTs = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        ultimoCambioAccion = accion;
        ultimoCambioTrabajador = trabajadorId;
        return nuevaVersion;
    }

    public long registrarPoll(String camara) {
        totalPolls.incrementAndGet();
        long version = versionActual.get();
        ultimaVersionServida.accumulateAndGet(version, Math::max);
        ultimoPollTs = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        if (camara != null && !camara.isBlank()) {
            ultimaCamaraPoll = camara.trim();
        }
        return version;
    }

    public long getVersionActual() {
        return versionActual.get();
    }

    public String generarEtag(long version, List<String> codigos) {
        String joined = codigos == null ? "" : codigos.stream()
                .filter(Objects::nonNull)
                .sorted()
                .collect(Collectors.joining(","));
        String hashHex = sha256HexPrefix(joined, 12);
        return "\"c-" + version + "-" + hashHex + "\"";
    }

    public Map<String, Object> obtenerEstadoVision(
            long totalRegistrados,
            long totalVigentes,
            long totalRevocados
    ) {
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        OffsetDateTime pollTs = ultimoPollTs;
        long version = versionActual.get();
        long servida = ultimaVersionServida.get();
        Long segundosDesdeUltimoPoll = pollTs == null
                ? null
                : Math.max(0L, Duration.between(pollTs, ahora).getSeconds());
        boolean sincronizado = pollTs != null && servida >= version;
        boolean visionActiva = segundosDesdeUltimoPoll != null && segundosDesdeUltimoPoll <= pollTimeoutSegundos;

        Map<String, Object> estado = new LinkedHashMap<>();
        estado.put("ts", ContratoConstantes.formatIso(ahora));
        estado.put("version_actual", version);
        estado.put("ultima_version_servida", servida);
        estado.put("sincronizado", sincronizado);
        estado.put("vision_activa", visionActiva);
        estado.put("ultimo_poll_ts", ContratoConstantes.formatIso(pollTs));
        estado.put("segundos_desde_ultimo_poll", segundosDesdeUltimoPoll);
        estado.put("ultima_camara_poll", ultimaCamaraPoll);
        estado.put("total_polls", totalPolls.get());
        estado.put("ultimo_cambio_ts", ContratoConstantes.formatIso(ultimoCambioTs));
        estado.put("ultimo_cambio_accion", ultimoCambioAccion);
        estado.put("ultimo_cambio_trabajador", ultimoCambioTrabajador);
        estado.put("total_trabajadores", totalRegistrados);
        estado.put("consentimientos_vigentes", totalVigentes);
        estado.put("consentimientos_revocados", totalRevocados);
        estado.put("trabajadores_pendientes", Math.max(0L, totalRegistrados - totalVigentes - totalRevocados));
        estado.put("poll_timeout_segundos", pollTimeoutSegundos);
        return estado;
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
}
