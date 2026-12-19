package cl.gremtech.backend.plan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component("planObra")
public class PlanObraHealthIndicator implements HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(PlanObraHealthIndicator.class);

    private final PlanActivoStore planActivoStore;
    private final PlanObraRepository planObraRepository;

    public PlanObraHealthIndicator(
            PlanActivoStore planActivoStore,
            PlanObraRepository planObraRepository
    ) {
        this.planActivoStore = planActivoStore;
        this.planObraRepository = planObraRepository;
    }

    @Override
    public Health health() {
        Map<String, Object> plan = planActivoStore.getPlan();
        String obraId = extraerObraCampo(plan, "id");
        String obraNombre = extraerObraCampo(plan, "nombre");
        String fechaPlan = extraerObraCampo(plan, "fecha");
        int zonas = contarElementos(plan, "zonas");
        int tareas = contarElementos(plan, "tareas");
        boolean persistidoEnBd = planActivoStore.getPlanPersistidoId() != null;
        Integer versionBd = planActivoStore.getVersionActiva();
        String origen = planActivoStore.getOrigenActivo();
        long versionesAlmacenadas = obtenerVersionesAlmacenadas();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("obra_id", obraId);
        details.put("obra_nombre", obraNombre);
        details.put("fecha_plan", fechaPlan);
        details.put("zonas", zonas);
        details.put("tareas", tareas);
        details.put("persistido_en_bd", persistidoEnBd);
        details.put("version_bd", versionBd);
        details.put("origen", origen);
        details.put("versiones_almacenadas", versionesAlmacenadas);

        return Health.up().withDetails(details).build();
    }

    private long obtenerVersionesAlmacenadas() {
        try {
            return planObraRepository.count();
        } catch (Exception ex) {
            log.warn("No se pudo consultar conteo de planes en BD para health check: {}", ex.getMessage());
            return 0L;
        }
    }

    private String extraerObraCampo(Map<String, Object> plan, String campo) {
        if (plan == null) {
            return null;
        }
        Object obraObj = plan.get("obra");
        if (!(obraObj instanceof Map<?, ?> obraMap)) {
            return null;
        }
        Object valor = obraMap.get(campo);
        return valor == null ? null : valor.toString();
    }

    private int contarElementos(Map<String, Object> plan, String clave) {
        if (plan == null) {
            return 0;
        }
        Object obj = plan.get(clave);
        return (obj instanceof List<?> list) ? list.size() : 0;
    }
}
