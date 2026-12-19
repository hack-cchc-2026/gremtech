package cl.gremtech.backend.escena;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Escena completa (con imágenes): `GET /api/escenas/{id}`. */
public record EscenaResponse(
        String id,
        String tipo,
        String ts,
        String camara,
        String fuente,
        String zona,
        Integer hora,
        Integer ancho,
        Integer alto,
        @JsonProperty("fondo_jpg") String fondoJpg,
        @JsonProperty("profundidad_png") String profundidadPng,
        @JsonProperty("profundidad_ancho") Integer profundidadAncho,
        @JsonProperty("profundidad_alto") Integer profundidadAlto,
        List<PeligroEscena> peligros,
        @JsonProperty("modelo_profundidad") String modeloProfundidad,
        boolean ilustrativa,
        @JsonProperty("es_ejemplo") boolean esEjemplo,
        String estado,
        String motivo,
        @JsonProperty("alerta_id") String alertaId
) {
}
