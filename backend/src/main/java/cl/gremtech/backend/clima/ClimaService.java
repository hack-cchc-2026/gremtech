package cl.gremtech.backend.clima;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ClimaService {

    public static final String UBICACION_NOMBRE = "Las Condes (CChC)";
    public static final String FUENTE_OPEN_METEO = "open-meteo";
    public static final String FUENTE_FALLBACK = "fallback_verano";
    public static final String FUENTE_MANUAL = "manual";

    private static final int HORA_INICIO = 8;
    private static final int HORA_FIN = 17;
    private static final int TOTAL_HORAS = HORA_FIN - HORA_INICIO + 1;
    private static final long FALLBACK_CACHE_TTL_SEGUNDOS = 60L;
    private static final String DEFAULT_CACHE_KEY = "__default__";
    private static final String DEFAULT_EMPRESA_ID = "EMP-01";

    private static final Map<Integer, ClimaHoraDto> PERFIL_VERANO = crearPerfilVerano();

    private final OpenMeteoClient openMeteoClient;
    private final ApplicationEventPublisher eventPublisher;
    private final long cacheTtlMinutos;
    private final ObjectProvider<EmpresaRegistryService> empresaRegistryServiceProvider;

    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private final Object cacheLock = new Object();

    private final ConcurrentHashMap<String, ConcurrentHashMap<Integer, ClimaHoraDto>> overrideManualPorEmpresa =
            new ConcurrentHashMap<>();

    private record CacheEntry(
            String fuenteBase,
            String fechaPronostico,
            Map<Integer, ClimaHoraDto> horasBase,
            OffsetDateTime actualizadoEn,
            Instant expiraEn
    ) {
    }

    public ClimaService(
            OpenMeteoClient openMeteoClient,
            ApplicationEventPublisher eventPublisher,
            long cacheTtlMinutos
    ) {
        this(openMeteoClient, eventPublisher, cacheTtlMinutos, null);
    }

    @Autowired
    public ClimaService(
            OpenMeteoClient openMeteoClient,
            ApplicationEventPublisher eventPublisher,
            @Value("${gremtech.clima.cache-ttl-minutos:15}") long cacheTtlMinutos,
            ObjectProvider<EmpresaRegistryService> empresaRegistryServiceProvider
    ) {
        this.openMeteoClient = openMeteoClient;
        this.eventPublisher = eventPublisher;
        this.cacheTtlMinutos = cacheTtlMinutos;
        this.empresaRegistryServiceProvider = empresaRegistryServiceProvider;
    }

    public static double calcularTgbh(double temperaturaC, double humedad) {
        double e = (humedad / 100.0) * 6.105 * Math.exp((17.27 * temperaturaC) / (237.7 + temperaturaC));
        return 0.567 * temperaturaC + 0.393 * e + 3.94;
    }

    public List<Map<String, Object>> obtenerClimaParaMotor(String fecha) {
        CacheEntry base = obtenerBase(fecha, false);
        Map<Integer, ClimaHoraDto> manualSnapshot = snapshotOverrides();

        List<Map<String, Object>> resultado = new ArrayList<>(TOTAL_HORAS);
        for (int hora = HORA_INICIO; hora <= HORA_FIN; hora++) {
            ClimaHoraDto efectivo = resolverHora(base, manualSnapshot, hora);
            resultado.add(efectivo.toMotorMap());
        }
        return resultado;
    }

    public Map<String, Object> obtenerResumenClima(String fecha) {
        CacheEntry base = obtenerBase(fecha, false);
        return construirResumen(base, normalizarFecha(fecha));
    }

    public Map<String, Object> registrarOverrideManual(ClimaManualRequest req) {
        validarOverrideManual(req);
        String empresaId = resolverEmpresaIdActual();
        ConcurrentHashMap<Integer, ClimaHoraDto> overrides =
                overrideManualPorEmpresa.computeIfAbsent(empresaId, k -> new ConcurrentHashMap<>());

        synchronized (overrides) {
            if (req.hora() == null) {
                for (int hora = HORA_INICIO; hora <= HORA_FIN; hora++) {
                    overrides.put(hora, new ClimaHoraDto(hora, req.temperaturaC(), req.humedad()));
                }
            } else {
                int hora = req.hora();
                overrides.put(hora, new ClimaHoraDto(hora, req.temperaturaC(), req.humedad()));
            }
        }

        eventPublisher.publishEvent(new ClimaActualizadoEvent("clima", null, empresaId));
        return obtenerResumenClima(null);
    }

    public Map<String, Object> limpiarOverrideManual() {
        String empresaId = resolverEmpresaIdActual();
        ConcurrentHashMap<Integer, ClimaHoraDto> overrides = overrideManualPorEmpresa.get(empresaId);
        if (overrides != null) {
            synchronized (overrides) {
                overrides.clear();
            }
        }

        eventPublisher.publishEvent(new ClimaActualizadoEvent("clima", null, empresaId));
        return obtenerResumenClima(null);
    }

    public Map<String, Object> refrescarPronostico(String fecha) {
        CacheEntry base = obtenerBase(fecha, true);
        return construirResumen(base, normalizarFecha(fecha));
    }

    private Map<String, Object> construirResumen(CacheEntry base, String fechaSolicitada) {
        Map<Integer, ClimaHoraDto> manualSnapshot = snapshotOverrides();

        List<Integer> horasOverride = new ArrayList<>();
        List<Map<String, Object>> clima = new ArrayList<>(TOTAL_HORAS);
        double tgbhMax = Double.NEGATIVE_INFINITY;

        for (int hora = HORA_INICIO; hora <= HORA_FIN; hora++) {
            if (manualSnapshot.containsKey(hora)) {
                horasOverride.add(hora);
            }
            ClimaHoraDto efectivo = resolverHora(base, manualSnapshot, hora);
            double tgbh = calcularTgbh(efectivo.temperaturaC(), efectivo.humedad());
            if (tgbh > tgbhMax) {
                tgbhMax = tgbh;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("hora", efectivo.hora());
            item.put("temperatura_c", efectivo.temperaturaC());
            item.put("humedad", efectivo.humedad());
            item.put("tgbh", redondear2(tgbh));
            clima.add(item);
        }

        String fuente;
        if (horasOverride.size() == TOTAL_HORAS) {
            fuente = FUENTE_MANUAL;
        } else if (!horasOverride.isEmpty()) {
            fuente = base.fuenteBase() + "+manual";
        } else {
            fuente = base.fuenteBase();
        }

        Map<String, Object> ubicacion = new LinkedHashMap<>();
        ubicacion.put("nombre", UBICACION_NOMBRE);
        ubicacion.put("latitud", openMeteoClient.getLatitud());
        ubicacion.put("longitud", openMeteoClient.getLongitud());
        ubicacion.put("timezone", openMeteoClient.getTimezone());

        Map<String, Object> resumen = new LinkedHashMap<>();
        resumen.put("ts", ContratoConstantes.nowIso());
        resumen.put("fuente", fuente);
        resumen.put("fuente_base", base.fuenteBase());
        resumen.put("ubicacion", ubicacion);
        resumen.put("fecha_solicitada", fechaSolicitada);
        resumen.put("fecha_pronostico", base.fechaPronostico());
        resumen.put("actualizado_en", ContratoConstantes.formatIso(base.actualizadoEn()));
        resumen.put("tgbh_max", redondear2(tgbhMax));
        resumen.put("alerta_calor", calcularAlertaCalor(tgbhMax));
        resumen.put("override_manual_activo", !horasOverride.isEmpty());
        resumen.put("horas_override", horasOverride);
        resumen.put("clima", clima);
        return resumen;
    }

    private CacheEntry obtenerBase(String fechaSolicitada, boolean forzarRefresh) {
        String fechaNorm = normalizarFecha(fechaSolicitada);
        String key = fechaNorm == null ? DEFAULT_CACHE_KEY : fechaNorm;

        if (!forzarRefresh) {
            CacheEntry cached = cache.get(key);
            if (cached != null && Instant.now().isBefore(cached.expiraEn())) {
                return cached;
            }
        }

        synchronized (cacheLock) {
            if (!forzarRefresh) {
                CacheEntry cached = cache.get(key);
                if (cached != null && Instant.now().isBefore(cached.expiraEn())) {
                    return cached;
                }
            } else {
                cache.clear();
            }

            Optional<OpenMeteoClient.PronosticoResultado> pronostico = openMeteoClient.obtenerPronostico(fechaNorm);
            OffsetDateTime tsActualizacion = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
            Instant ahora = Instant.now();

            CacheEntry nuevo;
            if (pronostico.isPresent()) {
                OpenMeteoClient.PronosticoResultado resultado = pronostico.get();
                Map<Integer, ClimaHoraDto> horasMap = new LinkedHashMap<>();
                for (ClimaHoraDto dto : resultado.horas()) {
                    horasMap.put(dto.hora(), dto);
                }
                Duration ttl = Duration.ofMinutes(Math.max(0L, cacheTtlMinutos));
                nuevo = new CacheEntry(
                        FUENTE_OPEN_METEO,
                        resultado.fechaPronostico(),
                        Collections.unmodifiableMap(horasMap),
                        tsActualizacion,
                        ahora.plus(ttl)
                );
            } else {
                nuevo = new CacheEntry(
                        FUENTE_FALLBACK,
                        null,
                        PERFIL_VERANO,
                        tsActualizacion,
                        ahora.plusSeconds(FALLBACK_CACHE_TTL_SEGUNDOS)
                );
            }

            cache.put(key, nuevo);
            return nuevo;
        }
    }

    private ClimaHoraDto resolverHora(CacheEntry base, Map<Integer, ClimaHoraDto> manualSnapshot, int hora) {
        ClimaHoraDto manual = manualSnapshot.get(hora);
        if (manual != null) {
            return manual;
        }
        ClimaHoraDto pronosticado = base.horasBase().get(hora);
        return pronosticado != null ? pronosticado : PERFIL_VERANO.get(hora);
    }

    private Map<Integer, ClimaHoraDto> snapshotOverrides() {
        String empresaId = resolverEmpresaIdActual();
        ConcurrentHashMap<Integer, ClimaHoraDto> overrides = overrideManualPorEmpresa.get(empresaId);
        if (overrides == null) {
            return Map.of();
        }
        synchronized (overrides) {
            return Map.copyOf(overrides);
        }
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

    private void validarOverrideManual(ClimaManualRequest req) {
        List<ValidationFieldError> errores = new ArrayList<>();
        if (req == null) {
            errores.add(new ValidationFieldError("body", null, "El cuerpo de la solicitud es obligatorio"));
            throw new EventoValidacionException("Error de validacion en clima manual", errores);
        }

        if (req.temperaturaC() == null) {
            errores.add(new ValidationFieldError("temperatura_c", null, "temperatura_c es obligatoria"));
        } else if (!Double.isFinite(req.temperaturaC()) || req.temperaturaC() < -20.0 || req.temperaturaC() > 60.0) {
            errores.add(new ValidationFieldError(
                    "temperatura_c",
                    req.temperaturaC(),
                    "temperatura_c debe estar entre -20.0 y 60.0"
            ));
        }

        if (req.humedad() == null) {
            errores.add(new ValidationFieldError("humedad", null, "humedad es obligatoria"));
        } else if (!Double.isFinite(req.humedad()) || req.humedad() < 0.0 || req.humedad() > 100.0) {
            errores.add(new ValidationFieldError(
                    "humedad",
                    req.humedad(),
                    "humedad debe estar entre 0.0 y 100.0"
            ));
        }

        if (req.hora() != null && (req.hora() < HORA_INICIO || req.hora() > HORA_FIN)) {
            errores.add(new ValidationFieldError(
                    "hora",
                    req.hora(),
                    "hora debe estar entre 8 y 17"
            ));
        }

        if (!errores.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en clima manual", errores);
        }
    }

    private String calcularAlertaCalor(double tgbhMax) {
        if (tgbhMax >= 30.0) {
            return "calor_30";
        }
        if (tgbhMax >= 28.0) {
            return "calor_28";
        }
        return "ninguna";
    }

    private String normalizarFecha(String fecha) {
        if (fecha == null || fecha.isBlank()) {
            return null;
        }
        return fecha.trim();
    }

    private double redondear2(double valor) {
        return Math.round(valor * 100.0) / 100.0;
    }

    private static Map<Integer, ClimaHoraDto> crearPerfilVerano() {
        Map<Integer, ClimaHoraDto> perfil = new LinkedHashMap<>();
        perfil.put(8, new ClimaHoraDto(8, 18.0, 55.0));
        perfil.put(9, new ClimaHoraDto(9, 20.0, 50.0));
        perfil.put(10, new ClimaHoraDto(10, 23.0, 46.0));
        perfil.put(11, new ClimaHoraDto(11, 25.0, 43.0));
        perfil.put(12, new ClimaHoraDto(12, 28.0, 40.0));
        perfil.put(13, new ClimaHoraDto(13, 30.0, 38.0));
        perfil.put(14, new ClimaHoraDto(14, 33.0, 35.0));
        perfil.put(15, new ClimaHoraDto(15, 34.0, 33.0));
        perfil.put(16, new ClimaHoraDto(16, 33.0, 33.0));
        perfil.put(17, new ClimaHoraDto(17, 30.0, 35.0));
        return Collections.unmodifiableMap(perfil);
    }
}
