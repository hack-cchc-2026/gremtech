package cl.gremtech.backend.plan;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gremtech.plan")
public class PlanProperties {

    private long maxArchivoBytes = 5_242_880L;
    private int maxFilasPorHoja = 500;
    private int historialDefaultLimit = 20;
    private boolean persistirEnBd = true;

    public long getMaxArchivoBytes() {
        return maxArchivoBytes;
    }

    public void setMaxArchivoBytes(long maxArchivoBytes) {
        this.maxArchivoBytes = maxArchivoBytes;
    }

    public int getMaxFilasPorHoja() {
        return maxFilasPorHoja;
    }

    public void setMaxFilasPorHoja(int maxFilasPorHoja) {
        this.maxFilasPorHoja = maxFilasPorHoja;
    }

    public int getHistorialDefaultLimit() {
        return historialDefaultLimit;
    }

    public void setHistorialDefaultLimit(int historialDefaultLimit) {
        this.historialDefaultLimit = historialDefaultLimit;
    }

    public boolean isPersistirEnBd() {
        return persistirEnBd;
    }

    public void setPersistirEnBd(boolean persistirEnBd) {
        this.persistirEnBd = persistirEnBd;
    }
}
