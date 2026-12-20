package cl.gremtech.backend.plano;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Cuerpo de `POST /api/planos/{id}/confirmar` (`plano_confirmar.json`). */
public record PlanoConfirmarPeticion(
        List<Zona> zonas,
        @JsonProperty("confirmado_por") String confirmadoPor
) {
    public record Zona(
            String id,
            String nombre,
            Boolean exterior,
            @JsonProperty("capacidad_personas") Integer capacidadPersonas
    ) {
    }
}
