package cl.gremtech.backend.alerta;

import com.fasterxml.jackson.annotation.JsonProperty;

public record AlertaEvaluarRequest(
        String usuario,
        String rol,
        @JsonProperty("criterio_riesgo") String criterioRiesgo,
        String nota
) {
}
