package cl.gremtech.backend.multiempresa;

import java.util.function.Supplier;

public final class TenantContext {

    private static final ThreadLocal<TenantInfo> CURRENT_TENANT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(TenantInfo tenant) {
        if (tenant == null) {
            CURRENT_TENANT.remove();
        } else {
            CURRENT_TENANT.set(tenant);
        }
    }

    public static TenantInfo get() {
        return CURRENT_TENANT.get();
    }

    public static String getEmpresaIdOrDefault(String defaultEmpresaId) {
        TenantInfo tenant = CURRENT_TENANT.get();
        return tenant != null && tenant.empresaId() != null && !tenant.empresaId().isBlank()
                ? tenant.empresaId()
                : defaultEmpresaId;
    }

    public static String getEsquemaOrDefault(String defaultEsquema) {
        TenantInfo tenant = CURRENT_TENANT.get();
        return tenant != null && tenant.esquema() != null && !tenant.esquema().isBlank()
                ? tenant.esquema()
                : defaultEsquema;
    }

    public static void clear() {
        CURRENT_TENANT.remove();
    }

    public static void runWithTenant(TenantInfo tenant, Runnable action) {
        TenantInfo anterior = CURRENT_TENANT.get();
        try {
            set(tenant);
            action.run();
        } finally {
            set(anterior);
        }
    }

    public static <T> T callWithTenant(TenantInfo tenant, Supplier<T> action) {
        TenantInfo anterior = CURRENT_TENANT.get();
        try {
            set(tenant);
            return action.get();
        } finally {
            set(anterior);
        }
    }
}
