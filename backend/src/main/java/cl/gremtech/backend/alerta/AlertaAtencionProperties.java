package cl.gremtech.backend.alerta;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;

@ConfigurationProperties(prefix = "gremtech.alertas.atencion")
public class AlertaAtencionProperties {

    private boolean schedulerEnabled = true;
    private long checkIntervalMs = 15000L;
    private long recordatorioAltaSegundos = 30L;
    private long recordatorioMediaSegundos = 60L;
    private long recordatorioBajaSegundos = 120L;
    private long slaAcuseAltaSegundos = 60L;
    private long slaAcuseMediaSegundos = 180L;
    private long slaAcuseBajaSegundos = 300L;
    private long slaResolucionAltaSegundos = 300L;
    private long slaResolucionMediaSegundos = 600L;
    private long slaResolucionBajaSegundos = 900L;
    private int maxRecordatorios = 10;
    private int accionMinCaracteres = 5;
    private int textoMaxCaracteres = 500;

    public long slaAcuseSegundosPara(String severidad) {
        return switch (normalizarSeveridad(severidad)) {
            case "alta" -> slaAcuseAltaSegundos;
            case "baja" -> slaAcuseBajaSegundos;
            default -> slaAcuseMediaSegundos;
        };
    }

    public long slaResolucionSegundosPara(String severidad) {
        return switch (normalizarSeveridad(severidad)) {
            case "alta" -> slaResolucionAltaSegundos;
            case "baja" -> slaResolucionBajaSegundos;
            default -> slaResolucionMediaSegundos;
        };
    }

    public long intervaloRecordatorioSegundosPara(String severidad) {
        return switch (normalizarSeveridad(severidad)) {
            case "alta" -> recordatorioAltaSegundos;
            case "baja" -> recordatorioBajaSegundos;
            default -> recordatorioMediaSegundos;
        };
    }

    private String normalizarSeveridad(String severidad) {
        if (severidad == null || severidad.isBlank()) {
            return "media";
        }
        return severidad.trim().toLowerCase(Locale.ROOT);
    }

    public boolean isSchedulerEnabled() {
        return schedulerEnabled;
    }

    public void setSchedulerEnabled(boolean schedulerEnabled) {
        this.schedulerEnabled = schedulerEnabled;
    }

    public long getCheckIntervalMs() {
        return checkIntervalMs;
    }

    public void setCheckIntervalMs(long checkIntervalMs) {
        this.checkIntervalMs = checkIntervalMs;
    }

    public long getRecordatorioAltaSegundos() {
        return recordatorioAltaSegundos;
    }

    public void setRecordatorioAltaSegundos(long recordatorioAltaSegundos) {
        this.recordatorioAltaSegundos = recordatorioAltaSegundos;
    }

    public long getRecordatorioMediaSegundos() {
        return recordatorioMediaSegundos;
    }

    public void setRecordatorioMediaSegundos(long recordatorioMediaSegundos) {
        this.recordatorioMediaSegundos = recordatorioMediaSegundos;
    }

    public long getRecordatorioBajaSegundos() {
        return recordatorioBajaSegundos;
    }

    public void setRecordatorioBajaSegundos(long recordatorioBajaSegundos) {
        this.recordatorioBajaSegundos = recordatorioBajaSegundos;
    }

    public long getSlaAcuseAltaSegundos() {
        return slaAcuseAltaSegundos;
    }

    public void setSlaAcuseAltaSegundos(long slaAcuseAltaSegundos) {
        this.slaAcuseAltaSegundos = slaAcuseAltaSegundos;
    }

    public long getSlaAcuseMediaSegundos() {
        return slaAcuseMediaSegundos;
    }

    public void setSlaAcuseMediaSegundos(long slaAcuseMediaSegundos) {
        this.slaAcuseMediaSegundos = slaAcuseMediaSegundos;
    }

    public long getSlaAcuseBajaSegundos() {
        return slaAcuseBajaSegundos;
    }

    public void setSlaAcuseBajaSegundos(long slaAcuseBajaSegundos) {
        this.slaAcuseBajaSegundos = slaAcuseBajaSegundos;
    }

    public long getSlaResolucionAltaSegundos() {
        return slaResolucionAltaSegundos;
    }

    public void setSlaResolucionAltaSegundos(long slaResolucionAltaSegundos) {
        this.slaResolucionAltaSegundos = slaResolucionAltaSegundos;
    }

    public long getSlaResolucionMediaSegundos() {
        return slaResolucionMediaSegundos;
    }

    public void setSlaResolucionMediaSegundos(long slaResolucionMediaSegundos) {
        this.slaResolucionMediaSegundos = slaResolucionMediaSegundos;
    }

    public long getSlaResolucionBajaSegundos() {
        return slaResolucionBajaSegundos;
    }

    public void setSlaResolucionBajaSegundos(long slaResolucionBajaSegundos) {
        this.slaResolucionBajaSegundos = slaResolucionBajaSegundos;
    }

    public int getMaxRecordatorios() {
        return maxRecordatorios;
    }

    public void setMaxRecordatorios(int maxRecordatorios) {
        this.maxRecordatorios = maxRecordatorios;
    }

    public int getAccionMinCaracteres() {
        return accionMinCaracteres;
    }

    public void setAccionMinCaracteres(int accionMinCaracteres) {
        this.accionMinCaracteres = accionMinCaracteres;
    }

    public int getTextoMaxCaracteres() {
        return textoMaxCaracteres;
    }

    public void setTextoMaxCaracteres(int textoMaxCaracteres) {
        this.textoMaxCaracteres = textoMaxCaracteres;
    }
}
