package cl.gremtech.backend.trabajador;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record ActualizarTrabajadorRequest(
        String alias,
        String rol,
        String cuadrilla,
        @JsonProperty("alias_alternativos") List<String> aliasAlternativos
) {
}
