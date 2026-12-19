package cl.gremtech.backend.trabajador;

import java.util.List;

public record ConsentimientosVigentesResponse(
        String ts,
        List<String> codigos
) {
}
