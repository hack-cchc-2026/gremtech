package cl.gremtech.backend.alerta;

import com.fasterxml.jackson.annotation.JsonProperty;

public record AlertaAtenderRequest(
        String usuario,
        String rol,
        @JsonProperty("accion_tomada") String accionTomada,
        @JsonProperty("criterio_riesgo") String criterioRiesgo,
        String ts
) {
}
