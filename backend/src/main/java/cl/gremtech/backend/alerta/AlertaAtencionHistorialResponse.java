package cl.gremtech.backend.alerta;

import com.fasterxml.jackson.annotation.JsonProperty;

public record AlertaAtencionHistorialResponse(
        Long id,
        @JsonProperty("alerta_id") String alertaId,
        String accion,
        @JsonProperty("estado_anterior") String estadoAnterior,
        @JsonProperty("estado_nuevo") String estadoNuevo,
        String usuario,
        String rol,
        @JsonProperty("nivel_escalamiento") Integer nivelEscalamiento,
        String detalle,
        String ts
) {
}
