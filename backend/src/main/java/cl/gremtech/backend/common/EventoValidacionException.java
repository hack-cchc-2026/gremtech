package cl.gremtech.backend.common;

import java.util.List;

public class EventoValidacionException extends RuntimeException {

    private final List<ValidationFieldError> errores;

    public EventoValidacionException(String message, List<ValidationFieldError> errores) {
        super(message);
        this.errores = errores == null ? List.of() : List.copyOf(errores);
    }

    public EventoValidacionException(List<ValidationFieldError> errores) {
        this("Error de validacion en el payload", errores);
    }

    public List<ValidationFieldError> getErrores() {
        return errores;
    }
}
