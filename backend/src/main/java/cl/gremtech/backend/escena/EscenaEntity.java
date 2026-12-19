package cl.gremtech.backend.escena;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * Escena del peligro (contrato v1.3): foto ya censurada y profundidad calculada sobre ella.
 * Las imágenes van en base64 como TEXT (no `bytea`) y se borran pasada la retención (24 h, criterio).
 */
@Entity
@Table(name = "escenas")
public class EscenaEntity {

    @Id
    private String id;

    private OffsetDateTime ts;

    private LocalDate fecha;

    private String zona;

    private Integer hora;

    private String camara;

    private String fuente;

    private Integer ancho;

    private Integer alto;

    @Column(columnDefinition = "TEXT")
    private String fondoJpg;

    @Column(columnDefinition = "TEXT")
    private String profundidadPng;

    private Integer profundidadAncho;

    private Integer profundidadAlto;

    private String modeloProfundidad;

    @Column(columnDefinition = "TEXT")
    private String peligrosJson;

    private String estado;

    @Column(columnDefinition = "TEXT")
    private String motivo;

    private String alertaId;

    private boolean esEjemplo;

    public EscenaEntity() {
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

    public String getZona() {
        return zona;
    }

    public void setZona(String zona) {
        this.zona = zona;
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

    public Integer getAncho() {
        return ancho;
    }

    public void setAncho(Integer ancho) {
        this.ancho = ancho;
    }

    public Integer getAlto() {
        return alto;
    }

    public void setAlto(Integer alto) {
        this.alto = alto;
    }

    public String getFondoJpg() {
        return fondoJpg;
    }

    public void setFondoJpg(String fondoJpg) {
        this.fondoJpg = fondoJpg;
    }

    public String getProfundidadPng() {
        return profundidadPng;
    }

    public void setProfundidadPng(String profundidadPng) {
        this.profundidadPng = profundidadPng;
    }

    public Integer getProfundidadAncho() {
        return profundidadAncho;
    }

    public void setProfundidadAncho(Integer profundidadAncho) {
        this.profundidadAncho = profundidadAncho;
    }

    public Integer getProfundidadAlto() {
        return profundidadAlto;
    }

    public void setProfundidadAlto(Integer profundidadAlto) {
        this.profundidadAlto = profundidadAlto;
    }

    public String getModeloProfundidad() {
        return modeloProfundidad;
    }

    public void setModeloProfundidad(String modeloProfundidad) {
        this.modeloProfundidad = modeloProfundidad;
    }

    public String getPeligrosJson() {
        return peligrosJson;
    }

    public void setPeligrosJson(String peligrosJson) {
        this.peligrosJson = peligrosJson;
    }

    public String getEstado() {
        return estado;
    }

    public void setEstado(String estado) {
        this.estado = estado;
    }

    public String getMotivo() {
        return motivo;
    }

    public void setMotivo(String motivo) {
        this.motivo = motivo;
    }

    public String getAlertaId() {
        return alertaId;
    }

    public void setAlertaId(String alertaId) {
        this.alertaId = alertaId;
    }

    public boolean isEsEjemplo() {
        return esEjemplo;
    }

    public void setEsEjemplo(boolean esEjemplo) {
        this.esEjemplo = esEjemplo;
    }
}
