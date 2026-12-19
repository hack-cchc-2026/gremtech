package cl.gremtech.backend.clima;

public record ClimaActualizadoEvent(
        String motivo,
        String fecha,
        String empresaId
) {
    public ClimaActualizadoEvent(String motivo, String fecha) {
        this(motivo, fecha, null);
    }
}
