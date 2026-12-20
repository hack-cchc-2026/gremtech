package cl.gremtech.backend.escena;

import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Borra cada hora las escenas más viejas que la retención (24 h, criterio). `@EnableScheduling` ya está activo. */
@Component
public class EscenaRetencion {

    private final EscenaService escenaService;
    private final EmpresaRegistryService empresaRegistryService;

    public EscenaRetencion(EscenaService escenaService, EmpresaRegistryService empresaRegistryService) {
        this.escenaService = escenaService;
        this.empresaRegistryService = empresaRegistryService;
    }

    @Scheduled(fixedDelay = 3_600_000)
    public void purgar() {
        for (TenantInfo tenant : empresaRegistryService.listarEmpresas()) {
            TenantContext.runWithTenant(tenant, escenaService::purgar);
        }
    }
}
