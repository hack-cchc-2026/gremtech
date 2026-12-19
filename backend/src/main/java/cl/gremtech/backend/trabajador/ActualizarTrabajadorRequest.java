package cl.gremtech.backend.trabajador;

public record ActualizarTrabajadorRequest(
        String alias,
        String rol,
        String cuadrilla
) {
}
