package cl.gremtech.backend.trabajador;

import java.util.List;

public record CrearTrabajadoresLoteRequest(
        List<CrearTrabajadorRequest> trabajadores
) {
}
