package cl.gremtech.backend.trabajador;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(
        name = "consentimiento_historial",
        indexes = {
                @Index(name = "idx_consentimiento_hist_trab", columnList = "trabajador_id")
        }
)
public class ConsentimientoHistorialEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trabajador_id")
    private String trabajadorId;

    private String accion;

    private String firmadoPor;

    @Column(columnDefinition = "TEXT")
    private String alcance;

    private LocalDate fechaConsentimiento;

    private String versionTexto;

    @Column(columnDefinition = "TEXT")
    private String motivo;

    private String actor;

    private OffsetDateTime ts;

    public ConsentimientoHistorialEntity() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTrabajadorId() {
        return trabajadorId;
    }

    public void setTrabajadorId(String trabajadorId) {
        this.trabajadorId = trabajadorId;
    }

    public String getAccion() {
        return accion;
    }

    public void setAccion(String accion) {
        this.accion = accion;
    }

    public String getFirmadoPor() {
        return firmadoPor;
    }

    public void setFirmadoPor(String firmadoPor) {
        this.firmadoPor = firmadoPor;
    }

    public String getAlcance() {
        return alcance;
    }

    public void setAlcance(String alcance) {
        this.alcance = alcance;
    }

    public LocalDate getFechaConsentimiento() {
        return fechaConsentimiento;
    }

    public void setFechaConsentimiento(LocalDate fechaConsentimiento) {
        this.fechaConsentimiento = fechaConsentimiento;
    }

    public String getVersionTexto() {
        return versionTexto;
    }

    public void setVersionTexto(String versionTexto) {
        this.versionTexto = versionTexto;
    }

    public String getMotivo() {
        return motivo;
    }

    public void setMotivo(String motivo) {
        this.motivo = motivo;
    }

    public String getActor() {
        return actor;
    }

    public void setActor(String actor) {
        this.actor = actor;
    }

    public OffsetDateTime getTs() {
        return ts;
    }

    public void setTs(OffsetDateTime ts) {
        this.ts = ts;
    }
}
