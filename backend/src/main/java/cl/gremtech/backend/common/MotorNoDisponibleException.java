package cl.gremtech.backend.common;

/**
 * El motor de riesgo no respondió o respondió con un ejemplo. Los endpoints que deben mostrar
 * cifras reales (por ejemplo `/api/escenas/{id}/impacto`) la lanzan en vez de usar el JSON de ejemplo.
 */
public class MotorNoDisponibleException extends RuntimeException {

    public MotorNoDisponibleException(String message) {
        super(message);
    }

    public MotorNoDisponibleException(String message, Throwable cause) {
        super(message, cause);
    }
}
