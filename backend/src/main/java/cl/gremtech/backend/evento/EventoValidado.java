package cl.gremtech.backend.evento;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record EventoValidado(
        OffsetDateTime ts,
        LocalDate fecha,
        int hora,
        String fuenteNormalizada,
        boolean horaSimulada,
        OffsetDateTime tsOriginal
) {
    public EventoValidado(OffsetDateTime ts, LocalDate fecha, int hora, String fuenteNormalizada) {
        this(ts, fecha, hora, fuenteNormalizada, false, null);
    }
}
