package cl.gremtech.backend.plan;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.Set;

@Component
public class PlanActivoStore {

    private static final Logger log = LoggerFactory.getLogger(PlanActivoStore.class);
    private static final int CAPACIDAD_DEFAULT = 8;

    private final ObjectMapper objectMapper;
    private final Path docsDir;

    private volatile Map<String, Object> plan = Map.of();
    private volatile Set<String> zonasValidas = Set.of();
    private volatile Map<String, Integer> capacidadPorZona = Map.of();

    public PlanActivoStore(
            ObjectMapper objectMapper,
            @Value("${gremtech.docs-dir:../docs}") String docsDirProperty
    ) {
        this.objectMapper = objectMapper;
        this.docsDir = resolveDocsDir(docsDirProperty);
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
        cargarPlanDesdeDisco();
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
            actualizarPlan(loaded);
            log.info("Plan activo cargado desde {} ({} zonas)", planFile, zonasValidas.size());
        } catch (Exception e) {
            log.error("Error cargando plan.json desde {}: {}", planFile, e.getMessage(), e);
        }
    }

    public synchronized void actualizarPlan(Map<String, Object> nuevoPlan) {
        if (nuevoPlan == null) {
            this.plan = Map.of();
            this.zonasValidas = Set.of();
            this.capacidadPorZona = Map.of();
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
}
