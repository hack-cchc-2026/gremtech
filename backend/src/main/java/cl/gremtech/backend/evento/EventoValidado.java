package cl.gremtech.backend.evento;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record EventoValidado(
        OffsetDateTime ts,
        LocalDate fecha,
        int hora,
        String fuenteNormalizada
) {
}
