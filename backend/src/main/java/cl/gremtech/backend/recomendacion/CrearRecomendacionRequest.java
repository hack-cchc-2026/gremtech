package cl.gremtech.backend.recomendacion;

import com.fasterxml.jackson.annotation.JsonProperty;

public record CrearRecomendacionRequest(
        String origen,
        @JsonProperty("alerta_id") String alertaId
) {
}
