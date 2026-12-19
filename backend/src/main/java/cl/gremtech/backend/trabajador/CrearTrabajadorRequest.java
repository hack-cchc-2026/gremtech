package cl.gremtech.backend.trabajador;

public record CrearTrabajadorRequest(
        String id,
        String alias,
        String rol,
        String cuadrilla
) {
}
