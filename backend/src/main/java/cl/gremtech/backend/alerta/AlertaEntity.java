package cl.gremtech.backend.alerta;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(name = "alertas")
public class AlertaEntity {

    @Id
    private String id;

    private String codigo;

    private String zona;

    private String severidad;

    private Integer track;

    private String trabajador;

    private String rol;

    @Column(columnDefinition = "TEXT")
    private String mensaje;

    @Column(columnDefinition = "TEXT")
    private String destinatariosJson;

    private boolean falsoPositivo;

    @Column(columnDefinition = "TEXT")
    private String motivoFalsoPositivo;

    private String escenaId;

    @Column(name = "faltantes_json", columnDefinition = "TEXT")
    private String faltantesJson;

    private OffsetDateTime ts;

    /** Plan de acción de la alerta (JSON): pasos, responsable, plazo y normativa citada. */
    @Column(name = "plan_accion_json", columnDefinition = "TEXT")
    private String planAccionJson;

    public String getPlanAccionJson() {
        return planAccionJson;
    }

    public void setPlanAccionJson(String planAccionJson) {
        this.planAccionJson = planAccionJson;
    }

    public AlertaEntity() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getCodigo() {
        return codigo;
    }

    public void setCodigo(String codigo) {
        this.codigo = codigo;
    }

    public String getZona() {
        return zona;
    }

    public void setZona(String zona) {
        this.zona = zona;
    }

    public String getSeveridad() {
        return severidad;
    }

    public void setSeveridad(String severidad) {
        this.severidad = severidad;
    }

    public Integer getTrack() {
        return track;
    }

    public void setTrack(Integer track) {
        this.track = track;
    }

    public String getTrabajador() {
        return trabajador;
    }

    public void setTrabajador(String trabajador) {
        this.trabajador = trabajador;
    }

    public String getRol() {
        return rol;
    }

    public void setRol(String rol) {
        this.rol = rol;
    }

    public String getMensaje() {
        return mensaje;
    }

    public void setMensaje(String mensaje) {
        this.mensaje = mensaje;
    }

    public String getDestinatariosJson() {
        return destinatariosJson;
    }

    public void setDestinatariosJson(String destinatariosJson) {
        this.destinatariosJson = destinatariosJson;
    }

    public boolean isFalsoPositivo() {
        return falsoPositivo;
    }

    public void setFalsoPositivo(boolean falsoPositivo) {
        this.falsoPositivo = falsoPositivo;
    }

    public String getMotivoFalsoPositivo() {
        return motivoFalsoPositivo;
    }

    public void setMotivoFalsoPositivo(String motivoFalsoPositivo) {
        this.motivoFalsoPositivo = motivoFalsoPositivo;
    }

    public String getEscenaId() {
        return escenaId;
    }

    public void setEscenaId(String escenaId) {
        this.escenaId = escenaId;
    }

    public String getFaltantesJson() {
        return faltantesJson;
    }

    public void setFaltantesJson(String faltantesJson) {
        this.faltantesJson = faltantesJson;
    }

    public OffsetDateTime getTs() {
        return ts;
    }

    public void setTs(OffsetDateTime ts) {
        this.ts = ts;
    }
}
