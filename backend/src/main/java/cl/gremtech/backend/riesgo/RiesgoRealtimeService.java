package cl.gremtech.backend.riesgo;

import cl.gremtech.backend.alerta.AlertaDispatchService;
import cl.gremtech.backend.clima.ClimaActualizadoEvent;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Service
public class RiesgoRealtimeService {

    private static final Logger log = LoggerFactory.getLogger(RiesgoRealtimeService.class);
    private static final double EPSILON = 1e-9;
    private static final double EPSILON_INCREMENTO_ALERTA = 1e-6;

    private final MotorClient motorClient;
    private final PlanActivoStore planActivoStore;
    private final ObraWebSocketHandler obraWebSocketHandler;
    private final AlertaDispatchService alertaDispatchService;
    private final EmpresaRegistryService empresaRegistryService;
    private final long debounceMs;
    private final double umbralIndiceAlto;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "riesgo-realtime-debounce");
        thread.setDaemon(true);
        return thread;
    });

    private final ConcurrentHashMap<String, TenantRiesgoState> estadosPorEmpresa = new ConcurrentHashMap<>();

    public RiesgoRealtimeService(
            MotorClient motorClient,
            PlanActivoStore planActivoStore,
            ObraWebSocketHandler obraWebSocketHandler,
            AlertaDispatchService alertaDispatchService,
            EmpresaRegistryService empresaRegistryService,
            @Value("${gremtech.riesgo.recalculo-debounce-ms:2000}") long debounceMs,
            @Value("${gremtech.riesgo.umbral-indice-alto:3.0}") double umbralIndiceAlto
    ) {
        this.motorClient = motorClient;
        this.planActivoStore = planActivoStore;
        this.obraWebSocketHandler = obraWebSocketHandler;
        this.alertaDispatchService = alertaDispatchService;
        this.empresaRegistryService = empresaRegistryService;
        this.debounceMs = debounceMs;
        this.umbralIndiceAlto = umbralIndiceAlto;
    }

    @PostConstruct
    void registrarSyncCallback() {
        obraWebSocketHandler.setSyncCallbackPorEmpresa(this::enviarUltimoRiesgoASesion);
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
    }

    public Map<String, Object> obtenerRiesgoVigente(String fecha) {
        TenantInfo tenant = empresaRegistryService.obtenerTenantActual();
        TenantRiesgoState state = obtenerEstado(tenant.empresaId());
        String fechaStr = (fecha != null && !fecha.isBlank()) ? fecha.trim() : null;
        List<Map<String, Object>> observado = motorClient.construirObservado(fechaStr);
        Map<String, Object> simulacion = motorClient.simular(planActivoStore.getPlan(), observado, fechaStr);
        LocalDate fechaParseada = parseFechaSilencioso(fechaStr);

        synchronized (state.recalculoLock) {
            if (simulacion != null && !simulacion.isEmpty()) {
                state.ultimaSimulacion = deepCopyMap(simulacion);
                state.ultimasCeldasPorClave = indexarCeldas(simulacion);
                state.ultimoEsEjemplo = Boolean.TRUE.equals(simulacion.get("es_ejemplo"));
            }
            if (fechaParseada != null) {
                state.ultimoFecha = fechaParseada;
            }
        }
        return simulacion;
    }

    @EventListener
    public void onClimaActualizado(ClimaActualizadoEvent event) {
        if (event.empresaId() != null && !event.empresaId().isBlank()) {
            Optional<TenantInfo> tenantOpt = empresaRegistryService.buscarPorId(event.empresaId());
            if (tenantOpt.isEmpty()) {
                log.warn("Empresa no encontrada en ClimaActualizadoEvent: {}", event.empresaId());
                return;
            }
            TenantInfo tenant = tenantOpt.get();
            TenantContext.runWithTenant(tenant, () -> procesarClimaActualizado(tenant, event));
            return;
        }
        TenantInfo tenant = empresaRegistryService.obtenerTenantActual();
        procesarClimaActualizado(tenant, event);
    }

    private void procesarClimaActualizado(TenantInfo tenant, ClimaActualizadoEvent event) {
        TenantRiesgoState state = obtenerEstado(tenant.empresaId());
        LocalDate fecha = state.ultimoFecha;
        if (event.fecha() != null && !event.fecha().isBlank()) {
            try {
                fecha = LocalDate.parse(event.fecha().trim());
            } catch (DateTimeParseException ex) {
                log.warn(
                        "Fecha invalida en ClimaActualizadoEvent '{}' (empresa={}). Se usa ultimoFecha={}",
                        event.fecha(),
                        tenant.empresaId(),
                        fecha
                );
            }
        }
        String motivo = (event.motivo() != null && !event.motivo().isBlank()) ? event.motivo() : "clima";
        invalidarYRecalcular(motivo, fecha);
    }

    public void solicitarRecalculo(String zona, Integer hora, LocalDate fecha, String motivo) {
        TenantInfo tenant = empresaRegistryService.obtenerTenantActual();
        TenantRiesgoState state = obtenerEstado(tenant.empresaId());
        String motivoNormalizado = (motivo != null && !motivo.isBlank()) ? motivo.trim() : "observacion";
        synchronized (state.pendingLock) {
            if (zona != null && !zona.isBlank() && hora != null) {
                state.celdasPendientes.add(claveCelda(zona.trim(), hora));
            }
            if (state.motivoPendiente == null
                    || prioridadMotivo(motivoNormalizado) >= prioridadMotivo(state.motivoPendiente)) {
                state.motivoPendiente = motivoNormalizado;
            }
            if (fecha != null) {
                state.fechaPendiente = fecha;
            }
            if (state.tareaPendiente != null) {
                state.tareaPendiente.cancel(false);
            }
            long delay = Math.max(0L, debounceMs);
            state.tareaPendiente = scheduler.schedule(
                    () -> TenantContext.runWithTenant(tenant, () -> ejecutarRecalculoSegura(tenant)),
                    delay,
                    TimeUnit.MILLISECONDS
            );
        }
    }

    public void invalidarYRecalcular(String motivo, LocalDate fecha) {
        String motivoNormalizado = (motivo != null && !motivo.isBlank()) ? motivo.trim() : "plan";
        solicitarRecalculo(null, null, fecha, motivoNormalizado);
    }

    public void enviarUltimoRiesgoASesion(String sessionId) {
        enviarUltimoRiesgoASesion(empresaRegistryService.obtenerTenantActual().empresaId(), sessionId);
    }

    public void enviarUltimoRiesgoASesion(String empresaId, String sessionId) {
        TenantRiesgoState state = obtenerEstado(empresaId);
        Map<String, Object> snapshot = state.ultimoWsRiesgo;
        if (snapshot != null) {
            obraWebSocketHandler.sendToSession(sessionId, snapshot);
        }
    }

    void ejecutarRecalculo() {
        ejecutarRecalculo(empresaRegistryService.obtenerTenantActual());
    }

    void ejecutarRecalculo(TenantInfo tenant) {
        TenantContext.runWithTenant(tenant, () -> ejecutarRecalculoEnTenant(tenant));
    }

    private void ejecutarRecalculoEnTenant(TenantInfo tenant) {
        TenantRiesgoState state = obtenerEstado(tenant.empresaId());
        Set<String> celdasDirty;
        String motivoEfectivo;
        LocalDate fechaSolicitada;
        synchronized (state.pendingLock) {
            celdasDirty = new LinkedHashSet<>(state.celdasPendientes);
            state.celdasPendientes.clear();
            motivoEfectivo = (state.motivoPendiente != null && !state.motivoPendiente.isBlank())
                    ? state.motivoPendiente
                    : "observacion";
            state.motivoPendiente = null;
            fechaSolicitada = state.fechaPendiente;
            state.fechaPendiente = null;
            state.tareaPendiente = null;
        }

        Map<String, Object> wsRiesgo = null;
        List<AlertaRiesgoAlto> alertasPendientes = new ArrayList<>();
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        String tsIso = ContratoConstantes.formatIso(ahora);

        synchronized (state.recalculoLock) {
            Map<String, Object> plan = planActivoStore.getPlan();
            if (plan == null || plan.isEmpty()) {
                return;
            }

            LocalDate fechaEfectiva = fechaSolicitada != null ? fechaSolicitada : state.ultimoFecha;
            String fechaStr = fechaEfectiva != null ? fechaEfectiva.toString() : null;

            Map<String, Map<String, Object>> antesMap;
            boolean antesEsEjemplo;
            if (state.ultimasCeldasPorClave.isEmpty()) {
                Map<String, Object> baseline = motorClient.simular(plan, List.of(), fechaStr);
                antesMap = indexarCeldas(baseline);
                antesEsEjemplo = baseline == null || Boolean.TRUE.equals(baseline.get("es_ejemplo"));
            } else {
                antesMap = copiarMapaCeldas(state.ultimasCeldasPorClave);
                antesEsEjemplo = state.ultimoEsEjemplo;
            }

            List<Map<String, Object>> observado = motorClient.construirObservado(fechaStr);
            Map<String, Object> despuesSim = motorClient.simular(plan, observado, fechaStr);
            if (despuesSim == null || despuesSim.isEmpty()) {
                log.warn(
                        "Recalculo de riesgo ({}, empresa={}) retorno respuesta vacia del motor",
                        motivoEfectivo,
                        tenant.empresaId()
                );
                return;
            }

            boolean esEjemplo = Boolean.TRUE.equals(despuesSim.get("es_ejemplo"));
            Map<String, Map<String, Object>> despuesMap = indexarCeldas(despuesSim);
            state.ultimaSimulacion = deepCopyMap(despuesSim);
            state.ultimasCeldasPorClave = copiarMapaCeldas(despuesMap);
            state.ultimoEsEjemplo = esEjemplo;
            if (fechaEfectiva != null) {
                state.ultimoFecha = fechaEfectiva;
            }

            List<Map.Entry<String, Map<String, Object>>> despuesOrdenado = new ArrayList<>(despuesMap.entrySet());
            despuesOrdenado.sort(Comparator
                    .comparing((Map.Entry<String, Map<String, Object>> e) -> extraerZona(e.getValue()))
                    .thenComparingInt(e -> extraerHora(e.getValue())));

            List<Map<String, Object>> antesCambio = new ArrayList<>();
            List<Map<String, Object>> despuesCambio = new ArrayList<>();

            for (Map.Entry<String, Map<String, Object>> entry : despuesOrdenado) {
                String key = entry.getKey();
                Map<String, Object> despues = entry.getValue();
                Map<String, Object> antes = antesMap.get(key);
                if (antes == null || celdaCambio(antes, despues)) {
                    if (antes != null) {
                        antesCambio.add(deepCopyMap(antes));
                    }
                    despuesCambio.add(deepCopyMap(despues));

                    double indiceDespues = toDouble(despues.get("indice"), 0.0);
                    Double indiceAntes = antes != null ? toDoubleObj(antes.get("indice")) : null;
                    if (!esEjemplo && !antesEsEjemplo
                            && indiceDespues >= umbralIndiceAlto
                            && (indiceAntes == null || indiceDespues > indiceAntes + EPSILON_INCREMENTO_ALERTA)) {
                        alertasPendientes.add(new AlertaRiesgoAlto(
                                extraerZona(despues),
                                extraerHora(despues),
                                indiceDespues,
                                indiceAntes
                        ));
                    } else if ((esEjemplo || antesEsEjemplo) && indiceDespues >= umbralIndiceAlto) {
                        log.debug(
                                "Omitiendo alerta RIESGO_ALTO_PROXIMA_HORA en {}#{} (empresa={}): datos de ejemplo/respaldo (antesEsEjemplo={}, esEjemplo={})",
                                extraerZona(despues),
                                extraerHora(despues),
                                tenant.empresaId(),
                                antesEsEjemplo,
                                esEjemplo
                        );
                    }
                }
            }

            if (despuesCambio.isEmpty()) {
                log.debug(
                        "Recalculo riesgo ({}, empresa={}) sin cambios en celdas (dirty={})",
                        motivoEfectivo,
                        tenant.empresaId(),
                        celdasDirty
                );
                return;
            }

            wsRiesgo = new LinkedHashMap<>();
            wsRiesgo.put("tipo", "riesgo");
            wsRiesgo.put("ts", tsIso);
            wsRiesgo.put("motivo", motivoEfectivo);
            wsRiesgo.put("es_ejemplo", esEjemplo);
            wsRiesgo.put("antes", antesCambio);
            wsRiesgo.put("despues", despuesCambio);
            state.ultimoWsRiesgo = wsRiesgo;
        }

        obraWebSocketHandler.marcarUltimoRiesgoTs(tsIso);
        obraWebSocketHandler.broadcast(wsRiesgo);

        for (AlertaRiesgoAlto alerta : alertasPendientes) {
            String antesTexto = alerta.indiceAntes() != null ? String.valueOf(alerta.indiceAntes()) : "0.0";
            String mensaje = "Riesgo alto en " + alerta.zona() + " (" + alerta.hora() + ":00): indice "
                    + alerta.indiceDespues() + " (antes " + antesTexto + ")";
            alertaDispatchService.emitirAlertaSiCorresponde(
                    "RIESGO_ALTO_PROXIMA_HORA",
                    alerta.zona(),
                    "alta",
                    null,
                    null,
                    null,
                    mensaje,
                    List.of("supervisor", "jefe_obra", "prevencionista"),
                    ahora
            );
        }
    }

    private void ejecutarRecalculoSegura(TenantInfo tenant) {
        try {
            ejecutarRecalculo(tenant);
        } catch (Exception e) {
            log.error("Error ejecutando recalculo de riesgo en tiempo real para empresa {}", tenant.empresaId(), e);
        }
    }

    private TenantRiesgoState obtenerEstado(String empresaId) {
        String key = (empresaId == null || empresaId.isBlank())
                ? empresaRegistryService.obtenerTenantActual().empresaId()
                : empresaId.trim().toUpperCase(Locale.ROOT);
        return estadosPorEmpresa.computeIfAbsent(key, k -> new TenantRiesgoState());
    }

    private boolean celdaCambio(Map<String, Object> antes, Map<String, Object> despues) {
        if (!numerosIguales(antes.get("prob"), despues.get("prob"))) {
            return true;
        }
        if (!numerosIguales(antes.get("indice"), despues.get("indice"))) {
            return true;
        }
        if (!numerosIguales(antes.get("personas"), despues.get("personas"))) {
            return true;
        }
        return !aportesIguales(antes.get("aportes"), despues.get("aportes"));
    }

    private boolean numerosIguales(Object a, Object b) {
        Double da = toDoubleObj(a);
        Double db = toDoubleObj(b);
        if (da == null && db == null) {
            return true;
        }
        if (da == null || db == null) {
            return false;
        }
        return Math.abs(da - db) <= EPSILON;
    }

    private boolean aportesIguales(Object a, Object b) {
        Map<String, Double> mapA = normalizarAportes(a);
        Map<String, Double> mapB = normalizarAportes(b);
        if (mapA.size() != mapB.size()) {
            return false;
        }
        for (Map.Entry<String, Double> entry : mapA.entrySet()) {
            Double valB = mapB.get(entry.getKey());
            if (valB == null || Math.abs(entry.getValue() - valB) > EPSILON) {
                return false;
            }
        }
        return true;
    }

    private Map<String, Double> normalizarAportes(Object raw) {
        if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) {
            return Map.of();
        }
        Map<String, Double> normalizado = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                continue;
            }
            Double value = toDoubleObj(entry.getValue());
            if (value != null && Math.abs(value) > EPSILON) {
                normalizado.put(key, value);
            }
        }
        return normalizado;
    }

    private Map<String, Map<String, Object>> indexarCeldas(Map<String, Object> simulacion) {
        Map<String, Map<String, Object>> index = new LinkedHashMap<>();
        if (simulacion == null) {
            return index;
        }
        Object celdasObj = simulacion.get("celdas");
        if (!(celdasObj instanceof List<?> celdas)) {
            return index;
        }
        for (Object item : celdas) {
            if (item instanceof Map<?, ?> rawMap) {
                Map<String, Object> copy = copyRawMap(rawMap);
                Object zonaObj = copy.get("zona");
                Object horaObj = copy.get("hora");
                if (zonaObj instanceof String zona && !zona.isBlank() && horaObj instanceof Number horaNum) {
                    index.put(claveCelda(zona, horaNum.intValue()), copy);
                }
            }
        }
        return index;
    }

    private Map<String, Map<String, Object>> copiarMapaCeldas(Map<String, Map<String, Object>> origen) {
        Map<String, Map<String, Object>> copia = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> entry : origen.entrySet()) {
            copia.put(entry.getKey(), deepCopyMap(entry.getValue()));
        }
        return copia;
    }

    private Map<String, Object> deepCopyMap(Map<String, Object> origen) {
        return copyRawMap(origen);
    }

    private Map<String, Object> copyRawMap(Map<?, ?> origen) {
        Map<String, Object> copia = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : origen.entrySet()) {
            copia.put(String.valueOf(entry.getKey()), deepCopyValue(entry.getValue()));
        }
        return copia;
    }

    private Object deepCopyValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return copyRawMap(map);
        }
        if (value instanceof List<?> list) {
            List<Object> copia = new ArrayList<>(list.size());
            for (Object item : list) {
                copia.add(deepCopyValue(item));
            }
            return copia;
        }
        return value;
    }

    private String claveCelda(String zona, int hora) {
        return zona + "#" + hora;
    }

    private String extraerZona(Map<String, Object> celda) {
        Object zona = celda.get("zona");
        return zona instanceof String s ? s : "";
    }

    private int extraerHora(Map<String, Object> celda) {
        Object hora = celda.get("hora");
        return hora instanceof Number n ? n.intValue() : 0;
    }

    private Double toDoubleObj(Object raw) {
        if (raw instanceof Number n) {
            return n.doubleValue();
        }
        if (raw instanceof String s && !s.isBlank()) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private double toDouble(Object raw, double defaultValue) {
        Double parsed = toDoubleObj(raw);
        return parsed != null ? parsed : defaultValue;
    }

    private int prioridadMotivo(String motivo) {
        if ("plan".equals(motivo)) {
            return 3;
        }
        if ("clima".equals(motivo)) {
            return 2;
        }
        return 1;
    }

    private LocalDate parseFechaSilencioso(String fecha) {
        if (fecha == null || fecha.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(fecha.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static final class TenantRiesgoState {
        private final Object recalculoLock = new Object();
        private final Object pendingLock = new Object();

        private Map<String, Object> ultimaSimulacion;
        private Map<String, Map<String, Object>> ultimasCeldasPorClave = new LinkedHashMap<>();
        private boolean ultimoEsEjemplo = false;
        private volatile Map<String, Object> ultimoWsRiesgo;
        private volatile LocalDate ultimoFecha;

        private final Set<String> celdasPendientes = new LinkedHashSet<>();
        private String motivoPendiente;
        private LocalDate fechaPendiente;
        private ScheduledFuture<?> tareaPendiente;
    }

    private record AlertaRiesgoAlto(
            String zona,
            int hora,
            double indiceDespues,
            Double indiceAntes
    ) {
    }
}
