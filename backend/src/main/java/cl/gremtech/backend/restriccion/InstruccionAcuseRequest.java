package cl.gremtech.backend.restriccion;

public record InstruccionAcuseRequest(
        String estado,
        String camara,
        String ts
) {
}
