package cl.gremtech.backend.alerta;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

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
        String ts,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("plan_accion") Map<String, Object> planAccion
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
            List<String> faltantes,
            String mensaje,
            List<String> destinatarios,
            boolean falsoPositivo,
            String motivoFalsoPositivo,
            String escenaId,
            String ts
    ) {
        this(id, tipo, codigo, zona, severidad, track, trabajador, rol, faltantes, mensaje, destinatarios,
                falsoPositivo, motivoFalsoPositivo, escenaId, ts, null);
    }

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
