package cl.gremtech.backend.clima;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ClimaManualRequest(
        @JsonProperty("temperatura_c") Double temperaturaC,
        Double humedad,
        Integer hora
) {
}
