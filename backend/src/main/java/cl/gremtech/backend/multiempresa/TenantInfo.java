package cl.gremtech.backend.multiempresa;

public record TenantInfo(
        String empresaId,
        String esquema,
        String nombre
) {
}
