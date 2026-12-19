package cl.gremtech.backend.escena;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Fila de `GET /api/escenas`: sin imágenes. */
public record EscenaResumenResponse(
        String id,
        String ts,
        String zona,
        Integer hora,
        List<PeligroEscena> peligros,
        String estado,
        @JsonProperty("alerta_id") String alertaId,
        @JsonProperty("es_ejemplo") boolean esEjemplo
) {
}
