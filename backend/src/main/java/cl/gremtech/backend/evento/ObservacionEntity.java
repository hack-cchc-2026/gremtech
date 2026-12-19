package cl.gremtech.backend.evento;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(name = "observaciones")
public class ObservacionEntity {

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

    private int personasCount;

    private int noIdentificadas;

    private int sinCasco;

    private int sinChaleco;

    private int cercaDePeligro;

    @Column(name = "temperatura_c")
    private Double temperaturaC;

    private Double humedad;

    @Column(columnDefinition = "TEXT")
    private String payloadJson;

    public ObservacionEntity() {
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

    public int getNoIdentificadas() {
        return noIdentificadas;
    }

    public void setNoIdentificadas(int noIdentificadas) {
        this.noIdentificadas = noIdentificadas;
    }

    public int getSinCasco() {
        return sinCasco;
    }

    public void setSinCasco(int sinCasco) {
        this.sinCasco = sinCasco;
    }

    public int getSinChaleco() {
        return sinChaleco;
    }

    public void setSinChaleco(int sinChaleco) {
        this.sinChaleco = sinChaleco;
    }

    public int getCercaDePeligro() {
        return cercaDePeligro;
    }

    public void setCercaDePeligro(int cercaDePeligro) {
        this.cercaDePeligro = cercaDePeligro;
    }

    public Double getTemperaturaC() {
        return temperaturaC;
    }

    public void setTemperaturaC(Double temperaturaC) {
        this.temperaturaC = temperaturaC;
    }

    public Double getHumedad() {
        return humedad;
    }

    public void setHumedad(Double humedad) {
        this.humedad = humedad;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public void setPayloadJson(String payloadJson) {
        this.payloadJson = payloadJson;
    }
}
