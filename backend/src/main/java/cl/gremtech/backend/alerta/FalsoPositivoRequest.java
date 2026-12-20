package cl.gremtech.backend.alerta;

public record FalsoPositivoRequest(
        String motivo,
        String usuario,
        String rol
) {
    public FalsoPositivoRequest(String motivo) {
        this(motivo, null, null);
    }
}
