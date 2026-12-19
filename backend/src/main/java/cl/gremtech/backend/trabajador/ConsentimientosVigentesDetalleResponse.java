package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record ConsentimientosVigentesDetalleResponse(
        String ts,
        long version,
        List<String> codigos,
        List<TrabajadorVigenteDto> trabajadores
) {
    public record TrabajadorVigenteDto(
            String id,
            @JsonProperty("qr_codigo") String qrCodigo,
            String alias,
            String rol,
            String cuadrilla,
            @JsonProperty("fecha_consentimiento") String fechaConsentimiento,
            @JsonProperty("valido_hasta") String validoHasta
    ) {
        public static TrabajadorVigenteDto fromEntity(TrabajadorEntity entity) {
            return new TrabajadorVigenteDto(
                    entity.getId(),
                    ContratoConstantes.QR_PREFIJO_TRABAJADOR + entity.getId(),
                    entity.getAlias(),
                    entity.getRol(),
                    entity.getCuadrilla(),
                    entity.getFechaConsentimiento() == null ? null : entity.getFechaConsentimiento().toString(),
                    entity.getValidoHasta() == null ? null : entity.getValidoHasta().toString()
            );
        }
    }
}
