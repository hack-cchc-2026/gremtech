package cl.gremtech.backend.common;

public class AccesoDenegadoEmpresaException extends RuntimeException {

    private final String codigo;

    public AccesoDenegadoEmpresaException(String message) {
        this("CAMARA_OTRA_EMPRESA", message);
    }

    public AccesoDenegadoEmpresaException(String codigo, String message) {
        super(message);
        this.codigo = (codigo == null || codigo.isBlank()) ? "ACCESO_DENEGADO" : codigo;
    }

    public String getCodigo() {
        return codigo;
    }
}
