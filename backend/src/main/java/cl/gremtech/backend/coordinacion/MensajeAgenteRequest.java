package cl.gremtech.backend.coordinacion;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

public record MensajeAgenteRequest(
        String de,
        String para,
        String accion,
        String zona,
        String texto,
        Map<String, String> refs,
        String modelo,
        @JsonProperty("es_ejemplo") Boolean esEjemplo
) {
}
