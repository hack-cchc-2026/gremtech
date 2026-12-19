package cl.gremtech.backend.alerta;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record AlertaResponse(
        String id,
        String tipo,
        String codigo,
        String zona,
        String severidad,
        Integer track,
        String trabajador,
        String rol,
        String mensaje,
        List<String> destinatarios,
        @JsonProperty("falso_positivo") boolean falsoPositivo,
        @JsonProperty("motivo_falso_positivo") String motivoFalsoPositivo,
        @JsonProperty("escena_id") String escenaId,
        String ts
) {
}
