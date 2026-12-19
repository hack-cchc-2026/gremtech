package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;
import java.util.List;

public record TrabajadorResponse(
        String id,
        String alias,
        @JsonProperty("alias_alternativos") List<String> aliasAlternativos,
        String rol,
        String cuadrilla,
        boolean consentimiento,
        @JsonProperty("fecha_consentimiento") String fechaConsentimiento,
        @JsonProperty("valido_hasta") String validoHasta,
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
        return fromEntity(entity, List.of());
    }

    public static TrabajadorResponse fromEntity(TrabajadorEntity entity, List<String> aliasAlternativos) {
        String id = entity.getId();
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        boolean consentimientoEfectivo = ContratoConstantes.consentimientoEfectivoVigente(
                entity.isConsentimiento(),
                entity.getValidoHasta(),
                hoy
        );
        String estado = ContratoConstantes.estadoConsentimiento(
                entity.isConsentimiento(),
                entity.getRevocadoEn(),
                entity.getValidoHasta(),
                hoy
        );
        List<String> aliasSeguros = (aliasAlternativos == null || aliasAlternativos.isEmpty())
                ? List.of()
                : List.copyOf(aliasAlternativos);
        return new TrabajadorResponse(
                id,
                entity.getAlias(),
                aliasSeguros,
                entity.getRol(),
                entity.getCuadrilla(),
                consentimientoEfectivo,
                entity.getFechaConsentimiento() == null ? null : entity.getFechaConsentimiento().toString(),
                entity.getValidoHasta() == null ? null : entity.getValidoHasta().toString(),
                entity.getAlcanceConsentimiento(),
                entity.getFirmadoPor(),
                ContratoConstantes.QR_PREFIJO_TRABAJADOR + id,
                "/api/trabajadores/" + id + "/qr",
                estado,
                entity.getVersionConsentimiento(),
                ContratoConstantes.formatIso(entity.getRevocadoEn()),
                entity.getMotivoRevocacion(),
                ContratoConstantes.formatIso(entity.getCreadoEn()),
                ContratoConstantes.formatIso(entity.getActualizadoEn())
        );
    }
}
