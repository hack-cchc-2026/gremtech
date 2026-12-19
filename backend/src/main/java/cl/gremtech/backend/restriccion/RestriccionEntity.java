package cl.gremtech.backend.restriccion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(name = "restricciones")
public class RestriccionEntity {

    @Id
    private String id;

    private String instruccionId;

    private String zona;

    private String desde;

    private String hasta;

    @Column(columnDefinition = "TEXT")
    private String rolesPermitidosJson;

    @Column(columnDefinition = "TEXT")
    private String motivo;

    private String origen;

    private boolean activa;

    private OffsetDateTime creadaEn;

    public RestriccionEntity() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getInstruccionId() {
        return instruccionId;
    }

    public void setInstruccionId(String instruccionId) {
        this.instruccionId = instruccionId;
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

    public boolean isActiva() {
        return activa;
    }

    public void setActiva(boolean activa) {
        this.activa = activa;
    }

    public OffsetDateTime getCreadaEn() {
        return creadaEn;
    }

    public void setCreadaEn(OffsetDateTime creadaEn) {
        this.creadaEn = creadaEn;
    }
}
