package cl.gremtech.backend.alerta;

import com.fasterxml.jackson.annotation.JsonInclude;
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
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> faltantes,
        String mensaje,
        List<String> destinatarios,
        @JsonProperty("falso_positivo") boolean falsoPositivo,
        @JsonProperty("motivo_falso_positivo") String motivoFalsoPositivo,
        @JsonProperty("escena_id") String escenaId,
        String ts
) {
    public AlertaResponse(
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
            boolean falsoPositivo,
            String motivoFalsoPositivo,
            String escenaId,
            String ts
    ) {
        this(
                id,
                tipo,
                codigo,
                zona,
                severidad,
                track,
                trabajador,
                rol,
                null,
                mensaje,
                destinatarios,
                falsoPositivo,
                motivoFalsoPositivo,
                escenaId,
                ts
        );
    }
}
