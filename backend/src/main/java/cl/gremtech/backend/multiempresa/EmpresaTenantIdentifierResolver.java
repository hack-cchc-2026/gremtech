package cl.gremtech.backend.multiempresa;

import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.stereotype.Component;

@Component
public class EmpresaTenantIdentifierResolver implements CurrentTenantIdentifierResolver<String> {

    private final EmpresaRegistryService empresaRegistryService;

    public EmpresaTenantIdentifierResolver(EmpresaRegistryService empresaRegistryService) {
        this.empresaRegistryService = empresaRegistryService;
    }

    @Override
    public String resolveCurrentTenantIdentifier() {
        return TenantContext.getEsquemaOrDefault(empresaRegistryService.getEsquemaDefecto());
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return true;
    }
}
