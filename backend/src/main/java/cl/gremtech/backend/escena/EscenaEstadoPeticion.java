package cl.gremtech.backend.escena;

/** Cuerpo de `PATCH /api/escenas/{id}`. */
public record EscenaEstadoPeticion(String estado, String motivo) {
}
