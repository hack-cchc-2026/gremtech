package cl.gremtech.backend.config;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.trabajador.ConsentimientoHistorialEntity;
import cl.gremtech.backend.trabajador.ConsentimientoHistorialRepository;
import cl.gremtech.backend.trabajador.TrabajadorEntity;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final ConsentimientoHistorialRepository consentimientoHistorialRepository;
    private final EmpresaRegistryService empresaRegistryService;
    private final boolean consentimientosDemo;

    public DemoDataSeeder(
            PlanActivoStore planActivoStore,
            TrabajadorRepository trabajadorRepository,
            boolean consentimientosDemo
    ) {
        this(planActivoStore, trabajadorRepository, null, null, consentimientosDemo);
    }

    public DemoDataSeeder(
            PlanActivoStore planActivoStore,
            TrabajadorRepository trabajadorRepository,
            ConsentimientoHistorialRepository consentimientoHistorialRepository,
            boolean consentimientosDemo
    ) {
        this(planActivoStore, trabajadorRepository, consentimientoHistorialRepository, null, consentimientosDemo);
    }

    @Autowired
    public DemoDataSeeder(
            PlanActivoStore planActivoStore,
            TrabajadorRepository trabajadorRepository,
            ConsentimientoHistorialRepository consentimientoHistorialRepository,
            EmpresaRegistryService empresaRegistryService,
            @Value("${gremtech.seed.consentimientos-demo:false}") boolean consentimientosDemo
    ) {
        this.planActivoStore = planActivoStore;
        this.trabajadorRepository = trabajadorRepository;
        this.consentimientoHistorialRepository = consentimientoHistorialRepository;
        this.empresaRegistryService = empresaRegistryService;
        this.consentimientosDemo = consentimientosDemo;
    }

    @Override
    public void run(String... args) {
        if (empresaRegistryService != null) {
            TenantInfo empresaDefecto = empresaRegistryService.obtenerEmpresaDefecto();
            TenantContext.runWithTenant(empresaDefecto, this::sembrarEmpresaActual);
            return;
        }
        sembrarEmpresaActual();
    }

    private void sembrarEmpresaActual() {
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
            String id = ContratoConstantes.normalizarTrabajadorId(asString(map.get("id")));
            if (id == null) {
                continue;
            }
            TrabajadorEntity entity = new TrabajadorEntity();
            entity.setId(id);
            entity.setAlias(ContratoConstantes.normalizarEspacios(asString(map.get("alias"))));
            entity.setRol(asString(map.get("rol")));
            entity.setCuadrilla(asString(map.get("cuadrilla")));
            entity.setCreadoEn(ahora);
            entity.setActualizadoEn(ahora);
            boolean registrarOtorgado = false;
            if (consentimientosDemo) {
                Object cons = map.get("consentimiento");
                boolean tieneCons = cons instanceof Boolean b && b;
                entity.setConsentimiento(tieneCons);
                if (tieneCons) {
                    conConsentimiento++;
                    registrarOtorgado = true;
                    entity.setFirmadoPor("demo_seed");
                    entity.setAlcanceConsentimiento("seguridad_y_asistencia_obra");
                    entity.setVersionConsentimiento("seed-demo-v1");
                    String fechaStr = asString(map.get("fecha_consentimiento"));
                    if (fechaStr != null && !fechaStr.isBlank()) {
                        entity.setFechaConsentimiento(LocalDate.parse(fechaStr.trim()));
                    }
                }
            } else {
                entity.setConsentimiento(false);
            }
            TrabajadorEntity saved = trabajadorRepository.save(entity);
            if (registrarOtorgado && consentimientoHistorialRepository != null) {
                ConsentimientoHistorialEntity historial = new ConsentimientoHistorialEntity();
                historial.setTrabajadorId(saved.getId());
                historial.setAccion("OTORGADO");
                historial.setFirmadoPor("demo_seed");
                historial.setAlcance("seguridad_y_asistencia_obra");
                historial.setFechaConsentimiento(saved.getFechaConsentimiento());
                historial.setVersionTexto("seed-demo-v1");
                historial.setMotivo(null);
                historial.setActor("demo_seed");
                historial.setTs(ahora);
                consentimientoHistorialRepository.save(historial);
            }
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
