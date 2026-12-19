package cl.gremtech.backend.plan;

public record PlanValidationIssue(
        String hoja,
        Integer fila,
        String columna,
        String codigo,
        String severidad,
        Object valor,
        String mensaje
) {
    public static PlanValidationIssue error(
            String hoja,
            Integer fila,
            String columna,
            String codigo,
            Object valor,
            String mensaje
    ) {
        return new PlanValidationIssue(hoja, fila, columna, codigo, "error", valor, mensaje);
    }

    public static PlanValidationIssue advertencia(
            String hoja,
            Integer fila,
            String columna,
            String codigo,
            Object valor,
            String mensaje
    ) {
        return new PlanValidationIssue(hoja, fila, columna, codigo, "advertencia", valor, mensaje);
    }

    public PlanValidationIssue comoError() {
        return new PlanValidationIssue(hoja, fila, columna, codigo, "error", valor, mensaje);
    }

    public String toHumanString() {
        StringBuilder sb = new StringBuilder();
        if (hoja != null && !hoja.isBlank()) {
            sb.append("Hoja ").append(hoja);
        }
        if (fila != null) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append("fila ").append(fila);
        }
        if (columna != null && !columna.isBlank()) {
            if (!sb.isEmpty()) {
                sb.append(" [").append(columna).append(']');
            } else {
                sb.append('[').append(columna).append(']');
            }
        }
        if (!sb.isEmpty()) {
            sb.append(": ");
        }
        sb.append(mensaje == null ? "" : mensaje);
        return sb.toString();
    }
}
