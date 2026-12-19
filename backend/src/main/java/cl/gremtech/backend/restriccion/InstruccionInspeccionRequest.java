package cl.gremtech.backend.restriccion;

import com.fasterxml.jackson.annotation.JsonProperty;

public record InstruccionInspeccionRequest(
        String zona,
        String motivo,
        String prioridad,
        @JsonProperty("mensaje_voz") String mensajeVoz,
        String origen,
        String modelo
) {
}
