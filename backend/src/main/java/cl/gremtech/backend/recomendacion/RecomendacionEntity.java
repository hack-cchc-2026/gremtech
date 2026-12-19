package cl.gremtech.backend.recomendacion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(name = "recomendaciones")
public class RecomendacionEntity {

    @Id
    private String id;

    private String estado;

    private String origen;

    private String alertaId;

    private String escenarioId;

    @Column(columnDefinition = "TEXT")
    private String resumen;

    @Column(columnDefinition = "TEXT")
    private String explicacion;

    @Column(columnDefinition = "TEXT")
    private String escenarioJson;

    @Column(columnDefinition = "TEXT")
    private String citasJson;

    private String modelo;

    private Double costoUsd;

    private boolean esEjemplo;

    @Column(columnDefinition = "TEXT")
    private String motivoDecision;

    private String usuarioDecision;

    private OffsetDateTime creadaEn;

    private OffsetDateTime decididaEn;

    public RecomendacionEntity() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getEstado() {
        return estado;
    }

    public void setEstado(String estado) {
        this.estado = estado;
    }

    public String getOrigen() {
        return origen;
    }

    public void setOrigen(String origen) {
        this.origen = origen;
    }

    public String getAlertaId() {
        return alertaId;
    }

    public void setAlertaId(String alertaId) {
        this.alertaId = alertaId;
    }

    public String getEscenarioId() {
        return escenarioId;
    }

    public void setEscenarioId(String escenarioId) {
        this.escenarioId = escenarioId;
    }

    public String getResumen() {
        return resumen;
    }

    public void setResumen(String resumen) {
        this.resumen = resumen;
    }

    public String getExplicacion() {
        return explicacion;
    }

    public void setExplicacion(String explicacion) {
        this.explicacion = explicacion;
    }

    public String getEscenarioJson() {
        return escenarioJson;
    }

    public void setEscenarioJson(String escenarioJson) {
        this.escenarioJson = escenarioJson;
    }

    public String getCitasJson() {
        return citasJson;
    }

    public void setCitasJson(String citasJson) {
        this.citasJson = citasJson;
    }

    public String getModelo() {
        return modelo;
    }

    public void setModelo(String modelo) {
        this.modelo = modelo;
    }

    public Double getCostoUsd() {
        return costoUsd;
    }

    public void setCostoUsd(Double costoUsd) {
        this.costoUsd = costoUsd;
    }

    public boolean isEsEjemplo() {
        return esEjemplo;
    }

    public void setEsEjemplo(boolean esEjemplo) {
        this.esEjemplo = esEjemplo;
    }

    public String getMotivoDecision() {
        return motivoDecision;
    }

    public void setMotivoDecision(String motivoDecision) {
        this.motivoDecision = motivoDecision;
    }

    public String getUsuarioDecision() {
        return usuarioDecision;
    }

    public void setUsuarioDecision(String usuarioDecision) {
        this.usuarioDecision = usuarioDecision;
    }

    public OffsetDateTime getCreadaEn() {
        return creadaEn;
    }

    public void setCreadaEn(OffsetDateTime creadaEn) {
        this.creadaEn = creadaEn;
    }

    public OffsetDateTime getDecididaEn() {
        return decididaEn;
    }

    public void setDecididaEn(OffsetDateTime decididaEn) {
        this.decididaEn = decididaEn;
    }
}
