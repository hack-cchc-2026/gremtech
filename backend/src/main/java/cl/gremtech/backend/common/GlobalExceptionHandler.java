package cl.gremtech.backend.common;

import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(EventoValidacionException.class)
    public ResponseEntity<ApiErrorResponse> handleEventoValidacion(EventoValidacionException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of("ERROR_VALIDACION", ex.getMessage(), ex.getErrores()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
        List<ValidationFieldError> errores = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> new ValidationFieldError(
                        err.getField(),
                        err.getRejectedValue(),
                        err.getDefaultMessage()
                ))
                .toList();
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of("ERROR_VALIDACION", "Error de validacion de argumentos", errores));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleHttpMessageNotReadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(
                        "JSON_INVALIDO",
                        "No se pudo interpretar el cuerpo JSON de la solicitud",
                        List.of()
                ));
    }

    @ExceptionHandler(RecursoNoEncontradoException.class)
    public ResponseEntity<ApiErrorResponse> handleRecursoNoEncontrado(RecursoNoEncontradoException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of("NOT_FOUND", ex.getMessage(), List.of()));
    }

    @ExceptionHandler(AccesoDenegadoEmpresaException.class)
    public ResponseEntity<ApiErrorResponse> handleAccesoDenegadoEmpresa(AccesoDenegadoEmpresaException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiErrorResponse.of(ex.getCodigo(), ex.getMessage(), List.of()));
    }

    @ExceptionHandler(ConflictoRecursoException.class)
    public ResponseEntity<ApiErrorResponse> handleConflictoRecurso(ConflictoRecursoException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of("CONFLICTO", ex.getMessage(), ex.getErrores()));
    }

    @ExceptionHandler(MotorNoDisponibleException.class)
    public ResponseEntity<ApiErrorResponse> handleMotorNoDisponible(MotorNoDisponibleException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(ApiErrorResponse.of("MOTOR_NO_DISPONIBLE", ex.getMessage(), List.of()));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleConstraintViolation(ConstraintViolationException ex) {
        List<ValidationFieldError> errores = ex.getConstraintViolations().stream()
                .map(v -> new ValidationFieldError(
                        v.getPropertyPath() == null ? "parametro" : v.getPropertyPath().toString(),
                        v.getInvalidValue(),
                        v.getMessage()
                ))
                .toList();
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of("ERROR_VALIDACION", "Error de validacion en parametros", errores));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(
                        "CONFLICTO",
                        "Conflicto de integridad de datos: el recurso o un campo unico ya existe",
                        List.of()
                ));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of("BAD_REQUEST", ex.getMessage(), List.of()));
    }
}
