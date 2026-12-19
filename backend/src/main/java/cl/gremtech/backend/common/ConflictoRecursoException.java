package cl.gremtech.backend.common;

import java.util.List;

public class ConflictoRecursoException extends RuntimeException {

    private final List<ValidationFieldError> errores;

    public ConflictoRecursoException(String message) {
        this(message, List.of());
    }

    public ConflictoRecursoException(String message, List<ValidationFieldError> errores) {
        super(message);
        this.errores = errores == null ? List.of() : List.copyOf(errores);
    }

    public List<ValidationFieldError> getErrores() {
        return errores;
    }
}
