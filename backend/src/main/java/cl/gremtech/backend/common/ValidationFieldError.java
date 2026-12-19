package cl.gremtech.backend.common;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ValidationFieldError(
        String campo,
        @JsonProperty("valor_rechazado") Object valorRechazado,
        String mensaje
) {
}
