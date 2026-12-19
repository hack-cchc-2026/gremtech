package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import com.fasterxml.jackson.annotation.JsonProperty;

public record TrabajadorResponse(
        String id,
        String alias,
        String rol,
        String cuadrilla,
        boolean consentimiento,
        @JsonProperty("fecha_consentimiento") String fechaConsentimiento,
        String alcance,
        @JsonProperty("firmado_por") String firmadoPor,
        @JsonProperty("qr_codigo") String qrCodigo,
        @JsonProperty("qr_url") String qrUrl,
        @JsonProperty("estado_consentimiento") String estadoConsentimiento,
        @JsonProperty("version_consentimiento") String versionConsentimiento,
        @JsonProperty("revocado_en") String revocadoEn,
        @JsonProperty("motivo_revocacion") String motivoRevocacion,
        @JsonProperty("creado_en") String creadoEn,
        @JsonProperty("actualizado_en") String actualizadoEn
) {
    public static TrabajadorResponse fromEntity(TrabajadorEntity entity) {
        String id = entity.getId();
        return new TrabajadorResponse(
                id,
                entity.getAlias(),
                entity.getRol(),
                entity.getCuadrilla(),
                entity.isConsentimiento(),
                entity.getFechaConsentimiento() == null ? null : entity.getFechaConsentimiento().toString(),
                entity.getAlcanceConsentimiento(),
                entity.getFirmadoPor(),
                ContratoConstantes.QR_PREFIJO_TRABAJADOR + id,
                "/api/trabajadores/" + id + "/qr",
                ContratoConstantes.estadoConsentimiento(entity.isConsentimiento(), entity.getRevocadoEn()),
                entity.getVersionConsentimiento(),
                ContratoConstantes.formatIso(entity.getRevocadoEn()),
                entity.getMotivoRevocacion(),
                ContratoConstantes.formatIso(entity.getCreadoEn()),
                ContratoConstantes.formatIso(entity.getActualizadoEn())
        );
    }
}
