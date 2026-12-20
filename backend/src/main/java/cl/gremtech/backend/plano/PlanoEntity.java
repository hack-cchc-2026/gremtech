package cl.gremtech.backend.plano;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/**
 * Lectura de un plano (contrato v1.4). No se guarda el archivo, solo su huella SHA-256, lo propuesto
 * y quién lo confirmó: queda el registro de qué entró al plan y de dónde salió.
 */
@Entity
@Table(name = "planos")
public class PlanoEntity {

    @Id
    private String id;

    private String estado;

    private String archivo;

    private String mediaType;

    private Integer paginas;

    private String checksumSha256;

    @Column(columnDefinition = "TEXT")
    private String zonasJson;

    @Column(columnDefinition = "TEXT")
    private String advertenciasJson;

    private String modelo;

    private Double costoUsd;

    private OffsetDateTime creadoEn;

    private String confirmadoPor;

    private OffsetDateTime confirmadoEn;

    @Column(columnDefinition = "TEXT")
    private String zonasConfirmadasJson;

    private Long planId;

    private Integer planVersion;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getEstado() {
        return estado;
    }

    public void setEstado(String estado) {
        this.estado = estado;
    }

    public String getArchivo() {
        return archivo;
    }

    public void setArchivo(String archivo) {
        this.archivo = archivo;
    }

    public String getMediaType() {
        return mediaType;
    }

    public void setMediaType(String mediaType) {
        this.mediaType = mediaType;
    }

    public Integer getPaginas() {
        return paginas;
    }

    public void setPaginas(Integer paginas) {
        this.paginas = paginas;
    }

    public String getChecksumSha256() {
        return checksumSha256;
    }

    public void setChecksumSha256(String checksumSha256) {
        this.checksumSha256 = checksumSha256;
    }

    public String getZonasJson() {
        return zonasJson;
    }

    public void setZonasJson(String zonasJson) {
        this.zonasJson = zonasJson;
    }

    public String getAdvertenciasJson() {
        return advertenciasJson;
    }

    public void setAdvertenciasJson(String advertenciasJson) {
        this.advertenciasJson = advertenciasJson;
    }

    public String getModelo() {
        return modelo;
    }

    public void setModelo(String modelo) {
        this.modelo = modelo;
    }

    public Double getCostoUsd() {
        return costoUsd;
    }

    public void setCostoUsd(Double costoUsd) {
        this.costoUsd = costoUsd;
    }

    public OffsetDateTime getCreadoEn() {
        return creadoEn;
    }

    public void setCreadoEn(OffsetDateTime creadoEn) {
        this.creadoEn = creadoEn;
    }

    public String getConfirmadoPor() {
        return confirmadoPor;
    }

    public void setConfirmadoPor(String confirmadoPor) {
        this.confirmadoPor = confirmadoPor;
    }

    public OffsetDateTime getConfirmadoEn() {
        return confirmadoEn;
    }

    public void setConfirmadoEn(OffsetDateTime confirmadoEn) {
        this.confirmadoEn = confirmadoEn;
    }

    public String getZonasConfirmadasJson() {
        return zonasConfirmadasJson;
    }

    public void setZonasConfirmadasJson(String zonasConfirmadasJson) {
        this.zonasConfirmadasJson = zonasConfirmadasJson;
    }

    public Long getPlanId() {
        return planId;
    }

    public void setPlanId(Long planId) {
        this.planId = planId;
    }

    public Integer getPlanVersion() {
        return planVersion;
    }

    public void setPlanVersion(Integer planVersion) {
        this.planVersion = planVersion;
    }
}
