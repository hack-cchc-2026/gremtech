package cl.gremtech.backend.evento;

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
        name = "observaciones_area",
        indexes = {
                @Index(name = "idx_obs_area_zona_ts", columnList = "zona, ts")
        }
)
public class ObservacionAreaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private OffsetDateTime ts;

    private LocalDate fecha;

    private Integer hora;

    private String camara;

    private String fuente;

    private String zona;

    private Double fps;

    @Column(name = "personas_count", nullable = false)
    private int personasCount;

    @Column(name = "maquinaria_json", columnDefinition = "TEXT")
    private String maquinariaJson;

    @Column(name = "peligros_json", columnDefinition = "TEXT")
    private String peligrosJson;

    @Column(name = "altura_persona_px")
    private Double alturaPersonaPx;

    @Column(name = "detalle_suficiente", nullable = false)
    private boolean detalleSuficiente;

    @Column(name = "payload_json", columnDefinition = "TEXT")
    private String payloadJson;

    public ObservacionAreaEntity() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public OffsetDateTime getTs() {
        return ts;
    }

    public void setTs(OffsetDateTime ts) {
        this.ts = ts;
    }

    public LocalDate getFecha() {
        return fecha;
    }

    public void setFecha(LocalDate fecha) {
        this.fecha = fecha;
    }

    public Integer getHora() {
        return hora;
    }

    public void setHora(Integer hora) {
        this.hora = hora;
    }

    public String getCamara() {
        return camara;
    }

    public void setCamara(String camara) {
        this.camara = camara;
    }

    public String getFuente() {
        return fuente;
    }

    public void setFuente(String fuente) {
        this.fuente = fuente;
    }

    public String getZona() {
        return zona;
    }

    public void setZona(String zona) {
        this.zona = zona;
    }

    public Double getFps() {
        return fps;
    }

    public void setFps(Double fps) {
        this.fps = fps;
    }

    public int getPersonasCount() {
        return personasCount;
    }

    public void setPersonasCount(int personasCount) {
        this.personasCount = personasCount;
    }

    public String getMaquinariaJson() {
        return maquinariaJson;
    }

    public void setMaquinariaJson(String maquinariaJson) {
        this.maquinariaJson = maquinariaJson;
    }

    public String getPeligrosJson() {
        return peligrosJson;
    }

    public void setPeligrosJson(String peligrosJson) {
        this.peligrosJson = peligrosJson;
    }

    public Double getAlturaPersonaPx() {
        return alturaPersonaPx;
    }

    public void setAlturaPersonaPx(Double alturaPersonaPx) {
        this.alturaPersonaPx = alturaPersonaPx;
    }

    public boolean isDetalleSuficiente() {
        return detalleSuficiente;
    }

    public void setDetalleSuficiente(boolean detalleSuficiente) {
        this.detalleSuficiente = detalleSuficiente;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public void setPayloadJson(String payloadJson) {
        this.payloadJson = payloadJson;
    }
}
