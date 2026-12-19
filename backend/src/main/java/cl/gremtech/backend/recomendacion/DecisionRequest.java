package cl.gremtech.backend.recomendacion;

public record DecisionRequest(
        String decision,
        String motivo,
        String usuario
) {
}
