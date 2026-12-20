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
        String ts,
        @JsonProperty("estado_atencion") String estadoAtencion,
        @JsonProperty("severidad_efectiva") String severidadEfectiva,
        @JsonProperty("nivel_escalamiento") Integer nivelEscalamiento,
        @JsonProperty("recordatorios_enviados") Integer recordatoriosEnviados,
        @JsonProperty("detecciones_recurrentes") Integer deteccionesRecurrentes,
        boolean bloqueante,
        @JsonProperty("requiere_acuse") boolean requiereAcuse,
        @JsonProperty("sla_acuse_segundos") long slaAcuseSegundos,
        boolean vencida,
        @JsonProperty("acusada_por") String acusadaPor,
        @JsonProperty("rol_acuse") String rolAcuse,
        @JsonProperty("acuse_ts") String acuseTs,
        @JsonProperty("tiempo_respuesta_seg") Long tiempoRespuestaSeg,
        @JsonProperty("nota_acuse") String notaAcuse,
        @JsonProperty("atendida_por") String atendidaPor,
        @JsonProperty("rol_atencion") String rolAtencion,
        @JsonProperty("accion_tomada") String accionTomada,
        @JsonProperty("criterio_riesgo") String criterioRiesgo,
        @JsonProperty("atendida_ts") String atendidaTs,
        @JsonProperty("tiempo_resolucion_seg") Long tiempoResolucionSeg,
        @JsonProperty("recomendacion_escalamiento_id") String recomendacionEscalamientoId
) {
}
