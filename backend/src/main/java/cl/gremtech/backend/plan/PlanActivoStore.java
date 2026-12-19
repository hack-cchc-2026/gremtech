package cl.gremtech.backend.plan;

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
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class PlanActivoStore {

    private static final Logger log = LoggerFactory.getLogger(PlanActivoStore.class);
    private static final int CAPACIDAD_DEFAULT = 8;

    private final ObjectMapper objectMapper;
    private final Path docsDir;
    private final ObjectProvider<PlanObraRepository> planObraRepositoryProvider;
    private final ObjectProvider<PlanProperties> planPropertiesProvider;

    private volatile Map<String, Object> plan = Map.of();
    private volatile Set<String> zonasValidas = Set.of();
    private volatile Map<String, Integer> capacidadPorZona = Map.of();
    private volatile Long planPersistidoId;
    private volatile Integer versionActiva;
    private volatile String origenActivo = "seed_ejemplo";

    public PlanActivoStore(ObjectMapper objectMapper, String docsDirProperty) {
        this(objectMapper, docsDirProperty, null, null);
    }

    @Autowired
    public PlanActivoStore(
            ObjectMapper objectMapper,
            @Value("${gremtech.docs-dir:../docs}") String docsDirProperty,
            ObjectProvider<PlanObraRepository> planObraRepositoryProvider,
            ObjectProvider<PlanProperties> planPropertiesProvider
    ) {
        this.objectMapper = objectMapper;
        this.docsDir = resolveDocsDir(docsDirProperty);
        this.planObraRepositoryProvider = planObraRepositoryProvider;
        this.planPropertiesProvider = planPropertiesProvider;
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
        if (!restaurarDesdeBdSiExiste()) {
            cargarPlanDesdeDisco();
        }
    }

    public synchronized boolean restaurarDesdeBdSiExiste() {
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
                log.warn("Registro activo de plan en BD (id={}) tiene plan_json vacio", entity.getId());
                return false;
            }
            Map<String, Object> loaded = objectMapper.readValue(
                    planJson,
                    new TypeReference<Map<String, Object>>() {}
            );
            if (loaded == null || loaded.isEmpty()) {
                log.warn("Registro activo de plan en BD (id={}) deserializo vacio", entity.getId());
                return false;
            }
            String origen = (entity.getOrigen() != null && !entity.getOrigen().isBlank())
                    ? entity.getOrigen()
                    : "restaurado";
            actualizarPlan(loaded, entity.getId(), entity.getVersion(), origen);
            log.info(
                    "Plan activo restaurado desde BD (id={}, version={}, origen={}, {} zonas)",
                    entity.getId(),
                    entity.getVersion(),
                    origen,
                    zonasValidas.size()
            );
            return true;
        } catch (Exception e) {
            log.warn("Error restaurando plan activo desde BD, se hara fallback a disco: {}", e.getMessage());
            return false;
        }
    }

    public synchronized void cargarPlanDesdeDisco() {
        Path planFile = getEjemplosDir().resolve("plan.json");
        if (!Files.exists(planFile)) {
            log.warn("No se encontro plan.json en {}", planFile);
            return;
        }
        try {
            Map<String, Object> loaded = objectMapper.readValue(
                    planFile.toFile(),
                    new TypeReference<Map<String, Object>>() {}
            );
            actualizarPlan(loaded, null, null, "seed_ejemplo");
            log.info("Plan activo cargado desde {} ({} zonas)", planFile, zonasValidas.size());
        } catch (Exception e) {
            log.error("Error cargando plan.json desde {}: {}", planFile, e.getMessage(), e);
        }
    }

    public synchronized void actualizarPlan(Map<String, Object> nuevoPlan) {
        actualizarPlan(nuevoPlan, null, null, "en_memoria");
    }

    public synchronized void actualizarPlan(
            Map<String, Object> nuevoPlan,
            Long planId,
            Integer version,
            String origen
    ) {
        if (nuevoPlan == null) {
            this.plan = Map.of();
            this.zonasValidas = Set.of();
            this.capacidadPorZona = Map.of();
            this.planPersistidoId = planId;
            this.versionActiva = version;
            this.origenActivo = (origen != null && !origen.isBlank()) ? origen : "en_memoria";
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

        this.plan = Collections.unmodifiableMap(copy);
        this.zonasValidas = Collections.unmodifiableSet(zonas);
        this.capacidadPorZona = Collections.unmodifiableMap(capacidades);
        this.planPersistidoId = planId;
        this.versionActiva = version;
        this.origenActivo = (origen != null && !origen.isBlank()) ? origen : "en_memoria";
    }

    public Map<String, Object> getPlan() {
        return plan;
    }

    public Set<String> getZonasValidas() {
        return zonasValidas;
    }

    public int getCapacidadZona(String zonaId) {
        if (zonaId == null) {
            return CAPACIDAD_DEFAULT;
        }
        return capacidadPorZona.getOrDefault(zonaId, CAPACIDAD_DEFAULT);
    }

    public Path getEjemplosDir() {
        return docsDir.resolve("ejemplos");
    }

    public Long getPlanPersistidoId() {
        return planPersistidoId;
    }

    public Integer getVersionActiva() {
        return versionActiva;
    }

    public String getOrigenActivo() {
        return origenActivo;
    }
}
