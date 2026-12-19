package cl.gremtech.backend.trabajador;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ConsentimientoRequest(
        @JsonProperty("firmado_por") String firmadoPor,
        String fecha,
        String alcance,
        Boolean aceptado,
        @JsonProperty("version_texto") String versionTexto,
        @JsonProperty("valido_hasta") String validoHasta
) {
}
