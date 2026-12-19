package cl.gremtech.backend.seguridad;

import com.fasterxml.jackson.annotation.JsonProperty;

public record DatoNoConfiable(
        @JsonProperty("dato_no_confiable") boolean datoNoConfiable,
        String origen,
        String contenido,
        boolean truncado,
        @JsonProperty("sospecha_inyeccion") boolean sospechaInyeccion
) {
}
