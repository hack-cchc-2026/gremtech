package cl.gremtech.backend.trabajador;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record CrearTrabajadorRequest(
        String id,
        String alias,
        String rol,
        String cuadrilla,
        @JsonProperty("alias_alternativos") List<String> aliasAlternativos
) {
}
