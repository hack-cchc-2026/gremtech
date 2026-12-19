package cl.gremtech.backend.trabajador;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gremtech.trabajadores")
public class TrabajadorProperties {

    private long qrCacheMaxSize = 512L;
    private long qrCacheTtlMinutos = 30L;
    private int maxLoteCreacion = 100;
    private int maxAliasAlternativos = 5;

    public long getQrCacheMaxSize() {
        return qrCacheMaxSize;
    }

    public void setQrCacheMaxSize(long qrCacheMaxSize) {
        this.qrCacheMaxSize = qrCacheMaxSize;
    }

    public long getQrCacheTtlMinutos() {
        return qrCacheTtlMinutos;
    }

    public void setQrCacheTtlMinutos(long qrCacheTtlMinutos) {
        this.qrCacheTtlMinutos = qrCacheTtlMinutos;
    }

    public int getMaxLoteCreacion() {
        return maxLoteCreacion;
    }

    public void setMaxLoteCreacion(int maxLoteCreacion) {
        this.maxLoteCreacion = maxLoteCreacion;
    }

    public int getMaxAliasAlternativos() {
        return maxAliasAlternativos;
    }

    public void setMaxAliasAlternativos(int maxAliasAlternativos) {
        this.maxAliasAlternativos = maxAliasAlternativos;
    }
}
