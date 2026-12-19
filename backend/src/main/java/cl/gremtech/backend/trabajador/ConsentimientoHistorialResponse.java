package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import com.fasterxml.jackson.annotation.JsonProperty;

public record ConsentimientoHistorialResponse(
        Long id,
        @JsonProperty("trabajador_id") String trabajadorId,
        String accion,
        @JsonProperty("firmado_por") String firmadoPor,
        String alcance,
        @JsonProperty("fecha_consentimiento") String fechaConsentimiento,
        @JsonProperty("version_texto") String versionTexto,
        String motivo,
        String actor,
        String ts
) {
    public static ConsentimientoHistorialResponse fromEntity(ConsentimientoHistorialEntity entity) {
        return new ConsentimientoHistorialResponse(
                entity.getId(),
                entity.getTrabajadorId(),
                entity.getAccion(),
                entity.getFirmadoPor(),
                entity.getAlcance(),
                entity.getFechaConsentimiento() == null ? null : entity.getFechaConsentimiento().toString(),
                entity.getVersionTexto(),
                entity.getMotivo(),
                entity.getActor(),
                ContratoConstantes.formatIso(entity.getTs())
        );
    }
}
