package cl.gremtech.backend.seguridad;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(
        name = "auditoria_herramientas",
        indexes = {
                @Index(name = "idx_auditoria_herr_ts", columnList = "ts")
        }
)
public class AuditoriaHerramientaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "empresa_id", nullable = false, length = 32)
    private String empresaId;

    @Column(nullable = false, length = 120)
    private String herramienta;

    @Column(name = "entrada_resumida", columnDefinition = "TEXT")
    private String entradaResumida;

    @Column(nullable = false, length = 32)
    private String resultado;

    @Column(name = "detalle_resultado", columnDefinition = "TEXT")
    private String detalleResultado;

    @Column(name = "costo_usd")
    private Double costoUsd;

    @Column(name = "duracion_ms")
    private Long duracionMs;

    @Column(name = "sospecha_inyeccion", nullable = false)
    private boolean sospechaInyeccion;

    @Column(nullable = false)
    private OffsetDateTime ts;

    public AuditoriaHerramientaEntity() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getEmpresaId() {
        return empresaId;
    }

    public void setEmpresaId(String empresaId) {
        this.empresaId = empresaId;
    }

    public String getHerramienta() {
        return herramienta;
    }

    public void setHerramienta(String herramienta) {
        this.herramienta = herramienta;
    }

    public String getEntradaResumida() {
        return entradaResumida;
    }

    public void setEntradaResumida(String entradaResumida) {
        this.entradaResumida = entradaResumida;
    }

    public String getResultado() {
        return resultado;
    }

    public void setResultado(String resultado) {
        this.resultado = resultado;
    }

    public String getDetalleResultado() {
        return detalleResultado;
    }

    public void setDetalleResultado(String detalleResultado) {
        this.detalleResultado = detalleResultado;
    }

    public Double getCostoUsd() {
        return costoUsd;
    }

    public void setCostoUsd(Double costoUsd) {
        this.costoUsd = costoUsd;
    }

    public Long getDuracionMs() {
        return duracionMs;
    }

    public void setDuracionMs(Long duracionMs) {
        this.duracionMs = duracionMs;
    }

    public boolean isSospechaInyeccion() {
        return sospechaInyeccion;
    }

    public void setSospechaInyeccion(boolean sospechaInyeccion) {
        this.sospechaInyeccion = sospechaInyeccion;
    }

    public OffsetDateTime getTs() {
        return ts;
    }

    public void setTs(OffsetDateTime ts) {
        this.ts = ts;
    }
}
