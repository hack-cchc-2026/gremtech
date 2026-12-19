package cl.gremtech.backend.trabajador;

import com.fasterxml.jackson.annotation.JsonProperty;

public record RevocarConsentimientoRequest(
        String motivo,
        @JsonProperty("revocado_por") String revocadoPor
) {
}
