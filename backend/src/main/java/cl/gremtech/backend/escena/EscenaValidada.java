package cl.gremtech.backend.escena;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** Escena ya revisada: lo que el servicio necesita para guardarla. */
public record EscenaValidada(
        OffsetDateTime ts,
        LocalDate fecha,
        int hora,
        boolean horaSimulada,
        String fuente,
        List<PeligroEscena> peligros
) {
}
