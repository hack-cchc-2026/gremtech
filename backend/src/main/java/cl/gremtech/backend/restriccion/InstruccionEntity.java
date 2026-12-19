package cl.gremtech.backend.restriccion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(name = "instrucciones")
public class InstruccionEntity {

    @Id
    private String id;

    private String recomendacionId;

    private String accion;

    private String zona;

    private String desde;

    private String hasta;

    @Column(columnDefinition = "TEXT")
    private String rolesPermitidosJson;

    @Column(columnDefinition = "TEXT")
    private String motivo;

    private String origen;

    @Column(columnDefinition = "TEXT")
    private String destinatariosJson;

    @Column(columnDefinition = "TEXT")
    private String mensajeVoz;

    private String estado;

    private String camaraAcuse;

    private OffsetDateTime acuseTs;

    private OffsetDateTime enviadaTs;

    @Column(length = 32)
    private String prioridad;

    @Column(name = "hallazgos_json", columnDefinition = "TEXT")
    private String hallazgosJson;

    public InstruccionEntity() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getRecomendacionId() {
        return recomendacionId;
    }

    public void setRecomendacionId(String recomendacionId) {
        this.recomendacionId = recomendacionId;
    }

    public String getAccion() {
        return accion;
    }

    public void setAccion(String accion) {
        this.accion = accion;
    }

    public String getZona() {
        return zona;
    }

    public void setZona(String zona) {
        this.zona = zona;
    }

    public String getDesde() {
        return desde;
    }

    public void setDesde(String desde) {
        this.desde = desde;
    }

    public String getHasta() {
        return hasta;
    }

    public void setHasta(String hasta) {
        this.hasta = hasta;
    }

    public String getRolesPermitidosJson() {
        return rolesPermitidosJson;
    }

    public void setRolesPermitidosJson(String rolesPermitidosJson) {
        this.rolesPermitidosJson = rolesPermitidosJson;
    }

    public String getMotivo() {
        return motivo;
    }

    public void setMotivo(String motivo) {
        this.motivo = motivo;
    }

    public String getOrigen() {
        return origen;
    }

    public void setOrigen(String origen) {
        this.origen = origen;
    }

    public String getDestinatariosJson() {
        return destinatariosJson;
    }

    public void setDestinatariosJson(String destinatariosJson) {
        this.destinatariosJson = destinatariosJson;
    }

    public String getMensajeVoz() {
        return mensajeVoz;
    }

    public void setMensajeVoz(String mensajeVoz) {
        this.mensajeVoz = mensajeVoz;
    }

    public String getEstado() {
        return estado;
    }

    public void setEstado(String estado) {
        this.estado = estado;
    }

    public String getCamaraAcuse() {
        return camaraAcuse;
    }

    public void setCamaraAcuse(String camaraAcuse) {
        this.camaraAcuse = camaraAcuse;
    }

    public OffsetDateTime getAcuseTs() {
        return acuseTs;
    }

    public void setAcuseTs(OffsetDateTime acuseTs) {
        this.acuseTs = acuseTs;
    }

    public OffsetDateTime getEnviadaTs() {
        return enviadaTs;
    }

    public void setEnviadaTs(OffsetDateTime enviadaTs) {
        this.enviadaTs = enviadaTs;
    }

    public String getPrioridad() {
        return prioridad;
    }

    public void setPrioridad(String prioridad) {
        this.prioridad = prioridad;
    }

    public String getHallazgosJson() {
        return hallazgosJson;
    }

    public void setHallazgosJson(String hallazgosJson) {
        this.hallazgosJson = hallazgosJson;
    }
}
