package cl.gremtech.backend.escena;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Cuerpo de `POST /api/escenas` (contrato v1.3, sección 1b). Los textos se validan en {@link EscenaValidator}. */
public record EscenaPeticion(
        String tipo,
        String ts,
        String camara,
        String fuente,
        String zona,
        Integer ancho,
        Integer alto,
        @JsonProperty("fondo_jpg") String fondoJpg,
        @JsonProperty("profundidad_png") String profundidadPng,
        @JsonProperty("profundidad_ancho") Integer profundidadAncho,
        @JsonProperty("profundidad_alto") Integer profundidadAlto,
        List<PeligroEscenaDto> peligros,
        @JsonProperty("modelo_profundidad") String modeloProfundidad,
        Boolean ilustrativa,
        @JsonProperty("es_ejemplo") Boolean esEjemplo
) {

    public record PeligroEscenaDto(
            String codigo,
            Double confianza,
            List<Number> caja
    ) {
    }
}
