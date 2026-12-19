package cl.gremtech.backend.config;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.trabajador.TrabajadorEntity;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@Component
public class DemoDataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final PlanActivoStore planActivoStore;
    private final TrabajadorRepository trabajadorRepository;
    private final boolean consentimientosDemo;

    public DemoDataSeeder(
            PlanActivoStore planActivoStore,
            TrabajadorRepository trabajadorRepository,
            @Value("${gremtech.seed.consentimientos-demo:false}") boolean consentimientosDemo
    ) {
        this.planActivoStore = planActivoStore;
        this.trabajadorRepository = trabajadorRepository;
        this.consentimientosDemo = consentimientosDemo;
    }

    @Override
    public void run(String... args) {
        if (planActivoStore.getPlan().isEmpty()) {
            planActivoStore.cargarPlanDesdeDisco();
        }
        if (trabajadorRepository.count() > 0) {
            return;
        }
        Object trabajadoresObj = planActivoStore.getPlan().get("trabajadores");
        if (!(trabajadoresObj instanceof List<?> lista)) {
            log.warn("No se encontraron trabajadores en plan.json para sembrar");
            return;
        }
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        int seeded = 0;
        int conConsentimiento = 0;
        for (Object item : lista) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            String id = asString(map.get("id"));
            if (id == null || id.isBlank()) {
                continue;
            }
            TrabajadorEntity entity = new TrabajadorEntity();
            entity.setId(id);
            entity.setAlias(asString(map.get("alias")));
            entity.setRol(asString(map.get("rol")));
            entity.setCuadrilla(asString(map.get("cuadrilla")));
            entity.setCreadoEn(ahora);
            entity.setActualizadoEn(ahora);
            if (consentimientosDemo) {
                Object cons = map.get("consentimiento");
                boolean tieneCons = cons instanceof Boolean b && b;
                entity.setConsentimiento(tieneCons);
                if (tieneCons) {
                    conConsentimiento++;
                    entity.setFirmadoPor("demo_seed");
                    entity.setAlcanceConsentimiento("seguridad_y_asistencia_obra");
                    entity.setVersionConsentimiento("seed-demo-v1");
                    String fechaStr = asString(map.get("fecha_consentimiento"));
                    if (fechaStr != null && !fechaStr.isBlank()) {
                        entity.setFechaConsentimiento(LocalDate.parse(fechaStr));
                    }
                }
            } else {
                entity.setConsentimiento(false);
            }
            trabajadorRepository.save(entity);
            seeded++;
        }
        log.info(
                "Sembrados {} trabajadores iniciales desde plan.json (consentimientos_demo={}, con_consentimiento={})",
                seeded,
                consentimientosDemo,
                conConsentimiento
        );
    }

    private String asString(Object value) {
        return value == null ? null : value.toString();
    }
}
