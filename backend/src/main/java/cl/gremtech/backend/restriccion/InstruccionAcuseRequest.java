package cl.gremtech.backend.restriccion;

import java.util.List;

public record InstruccionAcuseRequest(
        String estado,
        String camara,
        String ts,
        List<String> hallazgos
) {
}
