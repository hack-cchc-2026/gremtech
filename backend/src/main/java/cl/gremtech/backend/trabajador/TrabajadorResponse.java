package cl.gremtech.backend.trabajador;

import com.fasterxml.jackson.annotation.JsonProperty;

public record TrabajadorResponse(
        String id,
        String alias,
        String rol,
        String cuadrilla,
        boolean consentimiento,
        @JsonProperty("fecha_consentimiento") String fechaConsentimiento,
        String alcance,
        @JsonProperty("firmado_por") String firmadoPor
) {
    public static TrabajadorResponse fromEntity(TrabajadorEntity entity) {
        return new TrabajadorResponse(
                entity.getId(),
                entity.getAlias(),
                entity.getRol(),
                entity.getCuadrilla(),
                entity.isConsentimiento(),
                entity.getFechaConsentimiento() == null ? null : entity.getFechaConsentimiento().toString(),
                entity.getAlcanceConsentimiento(),
                entity.getFirmadoPor()
        );
    }
}
