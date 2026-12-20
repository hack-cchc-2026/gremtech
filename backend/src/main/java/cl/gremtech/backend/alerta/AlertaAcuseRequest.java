package cl.gremtech.backend.alerta;

public record AlertaAcuseRequest(
        String usuario,
        String rol,
        String nota,
        String ts
) {
}
