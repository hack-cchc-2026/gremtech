package cl.gremtech.backend.agente;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

@Entity
@Table(name = "mensajes_agente")
public class AgenteMensajeEntity {
    @Id
    private String id;
    private OffsetDateTime ts;
    private String de;
    private String para;
    private String accion;
    private String zona;
    @Column(columnDefinition = "TEXT")
    private String texto;
    @Column(columnDefinition = "TEXT")
    private String refsJson;
    private String modelo;
    private boolean esEjemplo;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public OffsetDateTime getTs() { return ts; }
    public void setTs(OffsetDateTime ts) { this.ts = ts; }
    public String getDe() { return de; }
    public void setDe(String de) { this.de = de; }
    public String getPara() { return para; }
    public void setPara(String para) { this.para = para; }
    public String getAccion() { return accion; }
    public void setAccion(String accion) { this.accion = accion; }
    public String getZona() { return zona; }
    public void setZona(String zona) { this.zona = zona; }
    public String getTexto() { return texto; }
    public void setTexto(String texto) { this.texto = texto; }
    public String getRefsJson() { return refsJson; }
    public void setRefsJson(String refsJson) { this.refsJson = refsJson; }
    public String getModelo() { return modelo; }
    public void setModelo(String modelo) { this.modelo = modelo; }
    public boolean isEsEjemplo() { return esEjemplo; }
    public void setEsEjemplo(boolean esEjemplo) { this.esEjemplo = esEjemplo; }
}
