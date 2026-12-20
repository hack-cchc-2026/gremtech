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

    private String motivoFalsoPositivo;

    private String escenaId;

    private OffsetDateTime ts;

    private String estadoAtencion;

    private String severidadEfectiva;

    private Integer nivelEscalamiento;

    private Integer recordatoriosEnviados;

    private Integer deteccionesRecurrentes;

    private Boolean bloqueante;

    private OffsetDateTime ultimoRecordatorioTs;

    private OffsetDateTime ultimoEscalamientoTs;

    private OffsetDateTime ultimaDeteccionTs;

    private String acusadaPor;

    private String rolAcuse;

    private OffsetDateTime acuseTs;

    private Long tiempoRespuestaSeg;

    @Column(columnDefinition = "TEXT")
    private String notaAcuse;

    private String atendidaPor;

    private String rolAtencion;

    private OffsetDateTime atendidaTs;

    private Long tiempoResolucionSeg;

    @Column(columnDefinition = "TEXT")
    private String accionTomada;

    private String criterioRiesgo;

    private String evaluadaPor;

    private OffsetDateTime evaluadaTs;

    private String recomendacionEscalamientoId;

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

    public OffsetDateTime getTs() {
        return ts;
    }

    public void setTs(OffsetDateTime ts) {
        this.ts = ts;
    }

    public String getEstadoAtencion() {
        return estadoAtencion;
    }

    public void setEstadoAtencion(String estadoAtencion) {
        this.estadoAtencion = estadoAtencion;
    }

    public String getSeveridadEfectiva() {
        return severidadEfectiva;
    }

    public void setSeveridadEfectiva(String severidadEfectiva) {
        this.severidadEfectiva = severidadEfectiva;
    }

    public Integer getNivelEscalamiento() {
        return nivelEscalamiento;
    }

    public void setNivelEscalamiento(Integer nivelEscalamiento) {
        this.nivelEscalamiento = nivelEscalamiento;
    }

    public Integer getRecordatoriosEnviados() {
        return recordatoriosEnviados;
    }

    public void setRecordatoriosEnviados(Integer recordatoriosEnviados) {
        this.recordatoriosEnviados = recordatoriosEnviados;
    }

    public Integer getDeteccionesRecurrentes() {
        return deteccionesRecurrentes;
    }

    public void setDeteccionesRecurrentes(Integer deteccionesRecurrentes) {
        this.deteccionesRecurrentes = deteccionesRecurrentes;
    }

    public Boolean getBloqueante() {
        return bloqueante;
    }

    public void setBloqueante(Boolean bloqueante) {
        this.bloqueante = bloqueante;
    }

    public OffsetDateTime getUltimoRecordatorioTs() {
        return ultimoRecordatorioTs;
    }

    public void setUltimoRecordatorioTs(OffsetDateTime ultimoRecordatorioTs) {
        this.ultimoRecordatorioTs = ultimoRecordatorioTs;
    }

    public OffsetDateTime getUltimoEscalamientoTs() {
        return ultimoEscalamientoTs;
    }

    public void setUltimoEscalamientoTs(OffsetDateTime ultimoEscalamientoTs) {
        this.ultimoEscalamientoTs = ultimoEscalamientoTs;
    }

    public OffsetDateTime getUltimaDeteccionTs() {
        return ultimaDeteccionTs;
    }

    public void setUltimaDeteccionTs(OffsetDateTime ultimaDeteccionTs) {
        this.ultimaDeteccionTs = ultimaDeteccionTs;
    }

    public String getAcusadaPor() {
        return acusadaPor;
    }

    public void setAcusadaPor(String acusadaPor) {
        this.acusadaPor = acusadaPor;
    }

    public String getRolAcuse() {
        return rolAcuse;
    }

    public void setRolAcuse(String rolAcuse) {
        this.rolAcuse = rolAcuse;
    }

    public OffsetDateTime getAcuseTs() {
        return acuseTs;
    }

    public void setAcuseTs(OffsetDateTime acuseTs) {
        this.acuseTs = acuseTs;
    }

    public Long getTiempoRespuestaSeg() {
        return tiempoRespuestaSeg;
    }

    public void setTiempoRespuestaSeg(Long tiempoRespuestaSeg) {
        this.tiempoRespuestaSeg = tiempoRespuestaSeg;
    }

    public String getNotaAcuse() {
        return notaAcuse;
    }

    public void setNotaAcuse(String notaAcuse) {
        this.notaAcuse = notaAcuse;
    }

    public String getAtendidaPor() {
        return atendidaPor;
    }

    public void setAtendidaPor(String atendidaPor) {
        this.atendidaPor = atendidaPor;
    }

    public String getRolAtencion() {
        return rolAtencion;
    }

    public void setRolAtencion(String rolAtencion) {
        this.rolAtencion = rolAtencion;
    }

    public OffsetDateTime getAtendidaTs() {
        return atendidaTs;
    }

    public void setAtendidaTs(OffsetDateTime atendidaTs) {
        this.atendidaTs = atendidaTs;
    }

    public Long getTiempoResolucionSeg() {
        return tiempoResolucionSeg;
    }

    public void setTiempoResolucionSeg(Long tiempoResolucionSeg) {
        this.tiempoResolucionSeg = tiempoResolucionSeg;
    }

    public String getAccionTomada() {
        return accionTomada;
    }

    public void setAccionTomada(String accionTomada) {
        this.accionTomada = accionTomada;
    }

    public String getCriterioRiesgo() {
        return criterioRiesgo;
    }

    public void setCriterioRiesgo(String criterioRiesgo) {
        this.criterioRiesgo = criterioRiesgo;
    }

    public String getEvaluadaPor() {
        return evaluadaPor;
    }

    public void setEvaluadaPor(String evaluadaPor) {
        this.evaluadaPor = evaluadaPor;
    }

    public OffsetDateTime getEvaluadaTs() {
        return evaluadaTs;
    }

    public void setEvaluadaTs(OffsetDateTime evaluadaTs) {
        this.evaluadaTs = evaluadaTs;
    }

    public String getRecomendacionEscalamientoId() {
        return recomendacionEscalamientoId;
    }

    public void setRecomendacionEscalamientoId(String recomendacionEscalamientoId) {
        this.recomendacionEscalamientoId = recomendacionEscalamientoId;
    }

    public String getEstadoAtencionEfectivo() {
        if (falsoPositivo) {
            return "descartada";
        }
        return (estadoAtencion != null && !estadoAtencion.isBlank()) ? estadoAtencion : "pendiente";
    }

    public String getSeveridadEfectivaOrBase() {
        return (severidadEfectiva != null && !severidadEfectiva.isBlank()) ? severidadEfectiva : severidad;
    }

    public int getNivelEscalamientoEfectivo() {
        return nivelEscalamiento != null ? nivelEscalamiento : 0;
    }

    public int getRecordatoriosEnviadosEfectivo() {
        return recordatoriosEnviados != null ? recordatoriosEnviados : 0;
    }

    public int getDeteccionesRecurrentesEfectivas() {
        return deteccionesRecurrentes != null ? deteccionesRecurrentes : 1;
    }

    public boolean isBloqueanteEfectivo() {
        String estado = getEstadoAtencionEfectivo();
        if ("atendida".equals(estado) || "descartada".equals(estado)) {
            return false;
        }
        if (bloqueante != null) {
            return bloqueante;
        }
        return "alta".equalsIgnoreCase(getSeveridadEfectivaOrBase());
    }

    public boolean isAbierta() {
        String estado = getEstadoAtencionEfectivo();
        return "pendiente".equals(estado) || "en_atencion".equals(estado);
    }
}
