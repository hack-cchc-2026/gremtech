package cl.gremtech.backend.trabajador;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(name = "trabajadores")
public class TrabajadorEntity {

    @Id
    private String id;

    private String alias;

    private String rol;

    private String cuadrilla;

    private boolean consentimiento;

    private String firmadoPor;

    private String alcanceConsentimiento;

    private LocalDate fechaConsentimiento;

    private OffsetDateTime revocadoEn;

    private String motivoRevocacion;

    private String versionConsentimiento;

    private OffsetDateTime creadoEn;

    private OffsetDateTime actualizadoEn;

    public TrabajadorEntity() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getAlias() {
        return alias;
    }

    public void setAlias(String alias) {
        this.alias = alias;
    }

    public String getRol() {
        return rol;
    }

    public void setRol(String rol) {
        this.rol = rol;
    }

    public String getCuadrilla() {
        return cuadrilla;
    }

    public void setCuadrilla(String cuadrilla) {
        this.cuadrilla = cuadrilla;
    }

    public boolean isConsentimiento() {
        return consentimiento;
    }

    public void setConsentimiento(boolean consentimiento) {
        this.consentimiento = consentimiento;
    }

    public String getFirmadoPor() {
        return firmadoPor;
    }

    public void setFirmadoPor(String firmadoPor) {
        this.firmadoPor = firmadoPor;
    }

    public String getAlcanceConsentimiento() {
        return alcanceConsentimiento;
    }

    public void setAlcanceConsentimiento(String alcanceConsentimiento) {
        this.alcanceConsentimiento = alcanceConsentimiento;
    }

    public LocalDate getFechaConsentimiento() {
        return fechaConsentimiento;
    }

    public void setFechaConsentimiento(LocalDate fechaConsentimiento) {
        this.fechaConsentimiento = fechaConsentimiento;
    }

    public OffsetDateTime getRevocadoEn() {
        return revocadoEn;
    }

    public void setRevocadoEn(OffsetDateTime revocadoEn) {
        this.revocadoEn = revocadoEn;
    }

    public String getMotivoRevocacion() {
        return motivoRevocacion;
    }

    public void setMotivoRevocacion(String motivoRevocacion) {
        this.motivoRevocacion = motivoRevocacion;
    }

    public String getVersionConsentimiento() {
        return versionConsentimiento;
    }

    public void setVersionConsentimiento(String versionConsentimiento) {
        this.versionConsentimiento = versionConsentimiento;
    }

    public OffsetDateTime getCreadoEn() {
        return creadoEn;
    }

    public void setCreadoEn(OffsetDateTime creadoEn) {
        this.creadoEn = creadoEn;
    }

    public OffsetDateTime getActualizadoEn() {
        return actualizadoEn;
    }

    public void setActualizadoEn(OffsetDateTime actualizadoEn) {
        this.actualizadoEn = actualizadoEn;
    }
}
