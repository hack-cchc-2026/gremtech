package cl.gremtech.backend.plan;

import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class PlanActivoStore {

    private static final Logger log = LoggerFactory.getLogger(PlanActivoStore.class);
    private static final int CAPACIDAD_DEFAULT = 8;
    private static final String DEFAULT_EMPRESA_ID = "EMP-01";

    private final ObjectMapper objectMapper;
    private final Path docsDir;
    private final ObjectProvider<PlanObraRepository> planObraRepositoryProvider;
    private final ObjectProvider<PlanProperties> planPropertiesProvider;
    private final ObjectProvider<EmpresaRegistryService> empresaRegistryServiceProvider;

    private final ConcurrentHashMap<String, TenantPlanState> estadosPorEmpresa = new ConcurrentHashMap<>();

    public PlanActivoStore(ObjectMapper objectMapper, String docsDirProperty) {
        this(objectMapper, docsDirProperty, null, null, null);
    }

    @Autowired
    public PlanActivoStore(
            ObjectMapper objectMapper,
            @Value("${gremtech.docs-dir:../docs}") String docsDirProperty,
            ObjectProvider<PlanObraRepository> planObraRepositoryProvider,
            ObjectProvider<PlanProperties> planPropertiesProvider,
            ObjectProvider<EmpresaRegistryService> empresaRegistryServiceProvider
    ) {
        this.objectMapper = objectMapper;
        this.docsDir = resolveDocsDir(docsDirProperty);
        this.planObraRepositoryProvider = planObraRepositoryProvider;
        this.planPropertiesProvider = planPropertiesProvider;
        this.empresaRegistryServiceProvider = empresaRegistryServiceProvider;
    }

    private Path resolveDocsDir(String docsDirProperty) {
        Path configured = Path.of(docsDirProperty).toAbsolutePath().normalize();
        if (Files.isDirectory(configured)) {
            return configured;
        }
        Path fallback = Path.of("docs").toAbsolutePath().normalize();
        if (Files.isDirectory(fallback)) {
            return fallback;
        }
        return configured;
    }

    @PostConstruct
    public void init() {
        EmpresaRegistryService empresaRegistryService = obtenerEmpresaRegistryService();
        if (empresaRegistryService != null) {
            for (TenantInfo tenant : empresaRegistryService.listarEmpresas()) {
                TenantContext.runWithTenant(tenant, () -> inicializarTenant(tenant));
            }
            return;
        }
        TenantInfo defaultTenant = new TenantInfo(DEFAULT_EMPRESA_ID, "emp_01", DEFAULT_EMPRESA_ID);
        inicializarTenant(defaultTenant);
    }

    public boolean restaurarDesdeBdSiExiste() {
        String empresaId = resolverEmpresaIdActual();
        TenantPlanState state = obtenerOCrearEstado(empresaId);
        synchronized (state) {
            return restaurarDesdeBdSiExisteInterno(empresaId, state);
        }
    }

    public void cargarPlanDesdeDisco() {
        TenantInfo tenant = resolverTenantActual();
        TenantPlanState state = obtenerOCrearEstado(tenant.empresaId());
        synchronized (state) {
            cargarPlanDesdeDiscoParaTenant(tenant, state);
        }
    }

    public void actualizarPlan(Map<String, Object> nuevoPlan) {
        actualizarPlan(nuevoPlan, null, null, "en_memoria");
    }

    public void actualizarPlan(
            Map<String, Object> nuevoPlan,
            Long planId,
            Integer version,
            String origen
    ) {
        String empresaId = resolverEmpresaIdActual();
        TenantPlanState state = obtenerOCrearEstado(empresaId);
        synchronized (state) {
            actualizarEstado(state, nuevoPlan, planId, version, origen);
        }
    }

    public Map<String, Object> getPlan() {
        return obtenerEstadoActualInicializado().plan;
    }

    public Set<String> getZonasValidas() {
        return obtenerEstadoActualInicializado().zonasValidas;
    }

    public int getCapacidadZona(String zonaId) {
        if (zonaId == null) {
            return CAPACIDAD_DEFAULT;
        }
        return obtenerEstadoActualInicializado().capacidadPorZona.getOrDefault(zonaId, CAPACIDAD_DEFAULT);
    }

    public Path getEjemplosDir() {
        return docsDir.resolve("ejemplos");
    }

    public Long getPlanPersistidoId() {
        return obtenerEstadoActualInicializado().planPersistidoId;
    }

    public Integer getVersionActiva() {
        return obtenerEstadoActualInicializado().versionActiva;
    }

    public String getOrigenActivo() {
        return obtenerEstadoActualInicializado().origenActivo;
    }

    private void inicializarTenant(TenantInfo tenant) {
        TenantPlanState state = obtenerOCrearEstado(tenant.empresaId());
        synchronized (state) {
            if (!restaurarDesdeBdSiExisteInterno(tenant.empresaId(), state)) {
                cargarPlanDesdeDiscoParaTenant(tenant, state);
            }
            state.inicializado = true;
        }
    }

    private boolean restaurarDesdeBdSiExisteInterno(String empresaId, TenantPlanState state) {
        PlanObraRepository repository = planObraRepositoryProvider == null
                ? null
                : planObraRepositoryProvider.getIfAvailable();
        PlanProperties properties = planPropertiesProvider == null
                ? null
                : planPropertiesProvider.getIfAvailable();
        boolean persistirEnBd = properties == null || properties.isPersistirEnBd();
        if (repository == null || !persistirEnBd) {
            return false;
        }
        try {
            Optional<PlanObraEntity> activoOpt = repository.findFirstByActivoTrueOrderByIdDesc();
            if (activoOpt.isEmpty()) {
                return false;
            }
            PlanObraEntity entity = activoOpt.get();
            String planJson = entity.getPlanJson();
            if (planJson == null || planJson.isBlank()) {
                log.warn("Registro activo de plan en BD (empresa={}, id={}) tiene plan_json vacio", empresaId, entity.getId());
                return false;
            }
            Map<String, Object> loaded = objectMapper.readValue(
                    planJson,
                    new TypeReference<Map<String, Object>>() {}
            );
            if (loaded == null || loaded.isEmpty()) {
                log.warn("Registro activo de plan en BD (empresa={}, id={}) deserializo vacio", empresaId, entity.getId());
                return false;
            }
            String origen = (entity.getOrigen() != null && !entity.getOrigen().isBlank())
                    ? entity.getOrigen()
                    : "restaurado";
            actualizarEstado(state, loaded, entity.getId(), entity.getVersion(), origen);
            log.info(
                    "Plan activo restaurado desde BD (empresa={}, id={}, version={}, origen={}, {} zonas)",
                    empresaId,
                    entity.getId(),
                    entity.getVersion(),
                    origen,
                    state.zonasValidas.size()
            );
            return true;
        } catch (Exception e) {
            log.warn(
                    "Error restaurando plan activo desde BD (empresa={}), se hara fallback a disco: {}",
                    empresaId,
                    e.getMessage()
            );
            return false;
        }
    }

    private void cargarPlanDesdeDiscoParaTenant(TenantInfo tenant, TenantPlanState state) {
        Path planFile = getEjemplosDir().resolve("plan.json");
        if (!Files.exists(planFile)) {
            log.warn("No se encontro plan.json en {}", planFile);
            state.inicializado = true;
            return;
        }
        try {
            Map<String, Object> loaded = objectMapper.readValue(
                    planFile.toFile(),
                    new TypeReference<Map<String, Object>>() {}
            );
            if (loaded != null && !esEmpresaDefecto(tenant.empresaId())) {
                loaded = adaptarPlanParaOtraEmpresa(loaded, tenant);
            }
            actualizarEstado(state, loaded, null, null, "seed_ejemplo");
            log.info(
                    "Plan activo cargado desde {} (empresa={}, {} zonas)",
                    planFile,
                    tenant.empresaId(),
                    state.zonasValidas.size()
            );
        } catch (Exception e) {
            state.inicializado = true;
            log.error(
                    "Error cargando plan.json desde {} (empresa={}): {}",
                    planFile,
                    tenant.empresaId(),
                    e.getMessage(),
                    e
            );
        }
    }

    private Map<String, Object> adaptarPlanParaOtraEmpresa(Map<String, Object> base, TenantInfo tenant) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        Map<String, Object> obraCopy = new LinkedHashMap<>();
        Object obraObj = copy.get("obra");
        if (obraObj instanceof Map<?, ?> obraMap) {
            for (Map.Entry<?, ?> entry : obraMap.entrySet()) {
                obraCopy.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        obraCopy.put("id", "OBRA-" + tenant.empresaId());
        obraCopy.put(
                "nombre",
                (tenant.nombre() != null && !tenant.nombre().isBlank()) ? tenant.nombre() : tenant.empresaId()
        );
        copy.put("obra", Collections.unmodifiableMap(obraCopy));
        copy.put("trabajadores", List.of());
        return copy;
    }

    private void actualizarEstado(
            TenantPlanState state,
            Map<String, Object> nuevoPlan,
            Long planId,
            Integer version,
            String origen
    ) {
        if (nuevoPlan == null) {
            state.plan = Map.of();
            state.zonasValidas = Set.of();
            state.capacidadPorZona = Map.of();
            state.planPersistidoId = planId;
            state.versionActiva = version;
            state.origenActivo = (origen != null && !origen.isBlank()) ? origen : "en_memoria";
            state.inicializado = true;
            return;
        }
        Map<String, Object> copy = new LinkedHashMap<>(nuevoPlan);
        Set<String> zonas = new LinkedHashSet<>();
        Map<String, Integer> capacidades = new LinkedHashMap<>();

        Object zonasObj = copy.get("zonas");
        if (zonasObj instanceof List<?> zonasList) {
            for (Object item : zonasList) {
                if (item instanceof Map<?, ?> zMap) {
                    Object idObj = zMap.get("id");
                    if (idObj instanceof String id && !id.isBlank()) {
                        zonas.add(id);
                        int cap = CAPACIDAD_DEFAULT;
                        Object capObj = zMap.get("capacidad_personas");
                        if (capObj instanceof Number n) {
                            cap = n.intValue();
                        }
                        capacidades.put(id, cap);
                    }
                }
            }
        }

        state.plan = Collections.unmodifiableMap(copy);
        state.zonasValidas = Collections.unmodifiableSet(zonas);
        state.capacidadPorZona = Collections.unmodifiableMap(capacidades);
        state.planPersistidoId = planId;
        state.versionActiva = version;
        state.origenActivo = (origen != null && !origen.isBlank()) ? origen : "en_memoria";
        state.inicializado = true;
    }

    private TenantPlanState obtenerEstadoActualInicializado() {
        TenantInfo tenant = resolverTenantActual();
        TenantPlanState state = obtenerOCrearEstado(tenant.empresaId());
        if (!state.inicializado) {
            synchronized (state) {
                if (!state.inicializado) {
                    TenantContext.runWithTenant(tenant, () -> {
                        if (!restaurarDesdeBdSiExisteInterno(tenant.empresaId(), state)) {
                            cargarPlanDesdeDiscoParaTenant(tenant, state);
                        }
                        state.inicializado = true;
                    });
                }
            }
        }
        return state;
    }

    private TenantPlanState obtenerOCrearEstado(String empresaId) {
        return estadosPorEmpresa.computeIfAbsent(normalizarEmpresaId(empresaId), k -> new TenantPlanState());
    }

    private EmpresaRegistryService obtenerEmpresaRegistryService() {
        return empresaRegistryServiceProvider == null ? null : empresaRegistryServiceProvider.getIfAvailable();
    }

    private boolean esEmpresaDefecto(String empresaId) {
        EmpresaRegistryService registry = obtenerEmpresaRegistryService();
        String defecto = registry != null ? registry.obtenerEmpresaDefecto().empresaId() : DEFAULT_EMPRESA_ID;
        return normalizarEmpresaId(defecto).equals(normalizarEmpresaId(empresaId));
    }

    private String resolverEmpresaIdActual() {
        return normalizarEmpresaId(resolverTenantActual().empresaId());
    }

    private TenantInfo resolverTenantActual() {
        TenantInfo actual = TenantContext.get();
        if (actual != null && actual.empresaId() != null && !actual.empresaId().isBlank()) {
            String empId = normalizarEmpresaId(actual.empresaId());
            if (empId.equals(actual.empresaId())) {
                return actual;
            }
            return new TenantInfo(empId, actual.esquema(), actual.nombre());
        }
        EmpresaRegistryService registry = obtenerEmpresaRegistryService();
        if (registry != null) {
            return registry.obtenerTenantActual();
        }
        return new TenantInfo(DEFAULT_EMPRESA_ID, "emp_01", DEFAULT_EMPRESA_ID);
    }

    private String normalizarEmpresaId(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_EMPRESA_ID;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static final class TenantPlanState {
        private volatile Map<String, Object> plan = Map.of();
        private volatile Set<String> zonasValidas = Set.of();
        private volatile Map<String, Integer> capacidadPorZona = Map.of();
        private volatile Long planPersistidoId;
        private volatile Integer versionActiva;
        private volatile String origenActivo = "seed_ejemplo";
        private volatile boolean inicializado = false;
    }
}
