package cl.gremtech.backend.coordinacion;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(
        name = "mensajes_agente",
        indexes = {
                @Index(name = "idx_mensajes_agente_fecha_ts", columnList = "fecha, ts")
        }
)
public class MensajeAgenteEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false)
    private OffsetDateTime ts;

    @Column(nullable = false)
    private LocalDate fecha;

    @Column(name = "de_actor", length = 32, nullable = false)
    private String deActor;

    @Column(name = "para_actor", length = 32, nullable = false)
    private String paraActor;

    @Column(length = 64, nullable = false)
    private String accion;

    @Column(length = 64)
    private String zona;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String texto;

    @Column(name = "instruccion_id", length = 64)
    private String instruccionId;

    @Column(name = "alerta_id", length = 64)
    private String alertaId;

    @Column(name = "recomendacion_id", length = 64)
    private String recomendacionId;

    @Column(length = 120)
    private String modelo;

    @Column(name = "es_ejemplo", nullable = false)
    private boolean esEjemplo;

    public MensajeAgenteEntity() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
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

    public String getDeActor() {
        return deActor;
    }

    public void setDeActor(String deActor) {
        this.deActor = deActor;
    }

    public String getParaActor() {
        return paraActor;
    }

    public void setParaActor(String paraActor) {
        this.paraActor = paraActor;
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

    public String getTexto() {
        return texto;
    }

    public void setTexto(String texto) {
        this.texto = texto;
    }

    public String getInstruccionId() {
        return instruccionId;
    }

    public void setInstruccionId(String instruccionId) {
        this.instruccionId = instruccionId;
    }

    public String getAlertaId() {
        return alertaId;
    }

    public void setAlertaId(String alertaId) {
        this.alertaId = alertaId;
    }

    public String getRecomendacionId() {
        return recomendacionId;
    }

    public void setRecomendacionId(String recomendacionId) {
        this.recomendacionId = recomendacionId;
    }

    public String getModelo() {
        return modelo;
    }

    public void setModelo(String modelo) {
        this.modelo = modelo;
    }

    public boolean isEsEjemplo() {
        return esEjemplo;
    }

    public void setEsEjemplo(boolean esEjemplo) {
        this.esEjemplo = esEjemplo;
    }
}
