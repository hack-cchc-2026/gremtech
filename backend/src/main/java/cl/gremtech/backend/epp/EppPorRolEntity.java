package cl.gremtech.backend.epp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(name = "epp_por_rol")
public class EppPorRolEntity {

    @Id
    @Column(name = "rol", length = 64)
    private String rol;

    @Column(name = "prendas_json", columnDefinition = "TEXT", nullable = false)
    private String prendasJson;

    @Column(name = "tipo", length = 32, nullable = false)
    private String tipo;

    @Column(name = "aviso", columnDefinition = "TEXT")
    private String aviso;

    @Column(name = "actualizado_en")
    private OffsetDateTime actualizadoEn;

    public EppPorRolEntity() {
    }

    public String getRol() {
        return rol;
    }

    public void setRol(String rol) {
        this.rol = rol;
    }

    public String getPrendasJson() {
        return prendasJson;
    }

    public void setPrendasJson(String prendasJson) {
        this.prendasJson = prendasJson;
    }

    public String getTipo() {
        return tipo;
    }

    public void setTipo(String tipo) {
        this.tipo = tipo;
    }

    public String getAviso() {
        return aviso;
    }

    public void setAviso(String aviso) {
        this.aviso = aviso;
    }

    public OffsetDateTime getActualizadoEn() {
        return actualizadoEn;
    }

    public void setActualizadoEn(OffsetDateTime actualizadoEn) {
        this.actualizadoEn = actualizadoEn;
    }
}
