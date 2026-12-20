package cl.gremtech.backend.seguridad;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gremtech.seguridad")
public class SeguridadProperties {

    private int maxLargoMotivo = 500;
    private int maxLargoTextoPlano = 4000;
    private int maxLargoTextoAgente = 500;

    public int getMaxLargoMotivo() {
        return maxLargoMotivo;
    }

    public void setMaxLargoMotivo(int maxLargoMotivo) {
        this.maxLargoMotivo = maxLargoMotivo;
    }

    public int getMaxLargoTextoPlano() {
        return maxLargoTextoPlano;
    }

    public void setMaxLargoTextoPlano(int maxLargoTextoPlano) {
        this.maxLargoTextoPlano = maxLargoTextoPlano;
    }

    public int getMaxLargoTextoAgente() {
        return maxLargoTextoAgente;
    }

    public void setMaxLargoTextoAgente(int maxLargoTextoAgente) {
        this.maxLargoTextoAgente = maxLargoTextoAgente;
    }
}
