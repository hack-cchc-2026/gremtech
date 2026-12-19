package cl.gremtech.backend.common;

import java.util.List;

public record ApiErrorResponse(
        boolean ok,
        String codigo,
        String mensaje,
        String ts,
        List<ValidationFieldError> errores
) {
    public static ApiErrorResponse of(String codigo, String mensaje, List<ValidationFieldError> errores) {
        return new ApiErrorResponse(
                false,
                codigo,
                mensaje,
                ContratoConstantes.nowIso(),
                errores == null ? List.of() : errores
        );
    }
}
