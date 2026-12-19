package cl.gremtech.backend.plan;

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
        name = "planes_obra",
        indexes = {
                @Index(name = "idx_planes_obra_activo", columnList = "activo"),
                @Index(name = "idx_planes_obra_obra_id", columnList = "obra_id"),
                @Index(name = "idx_planes_obra_creado_en", columnList = "creado_en")
        }
)
public class PlanObraEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Integer version;

    @Column(name = "obra_id")
    private String obraId;

    @Column(name = "obra_nombre")
    private String obraNombre;

    @Column(name = "fecha_plan")
    private LocalDate fechaPlan;

    private String origen;

    @Column(name = "nombre_archivo")
    private String nombreArchivo;

    @Column(name = "checksum_sha256", length = 64)
    private String checksumSha256;

    private boolean activo;

    @Column(name = "zonas_count")
    private int zonasCount;

    @Column(name = "cuadrillas_count")
    private int cuadrillasCount;

    @Column(name = "maquinas_count")
    private int maquinasCount;

    @Column(name = "tareas_count")
    private int tareasCount;

    @Column(name = "trabajadores_count")
    private int trabajadoresCount;

    @Column(name = "advertencias_count")
    private int advertenciasCount;

    @Column(name = "plan_json", columnDefinition = "TEXT")
    private String planJson;

    @Column(name = "advertencias_json", columnDefinition = "TEXT")
    private String advertenciasJson;

    @Column(name = "cargado_por")
    private String cargadoPor;

    @Column(name = "creado_en")
    private OffsetDateTime creadoEn;

    public PlanObraEntity() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public String getObraId() {
        return obraId;
    }

    public void setObraId(String obraId) {
        this.obraId = obraId;
    }

    public String getObraNombre() {
        return obraNombre;
    }

    public void setObraNombre(String obraNombre) {
        this.obraNombre = obraNombre;
    }

    public LocalDate getFechaPlan() {
        return fechaPlan;
    }

    public void setFechaPlan(LocalDate fechaPlan) {
        this.fechaPlan = fechaPlan;
    }

    public String getOrigen() {
        return origen;
    }

    public void setOrigen(String origen) {
        this.origen = origen;
    }

    public String getNombreArchivo() {
        return nombreArchivo;
    }

    public void setNombreArchivo(String nombreArchivo) {
        this.nombreArchivo = nombreArchivo;
    }

    public String getChecksumSha256() {
        return checksumSha256;
    }

    public void setChecksumSha256(String checksumSha256) {
        this.checksumSha256 = checksumSha256;
    }

    public boolean isActivo() {
        return activo;
    }

    public void setActivo(boolean activo) {
        this.activo = activo;
    }

    public int getZonasCount() {
        return zonasCount;
    }

    public void setZonasCount(int zonasCount) {
        this.zonasCount = zonasCount;
    }

    public int getCuadrillasCount() {
        return cuadrillasCount;
    }

    public void setCuadrillasCount(int cuadrillasCount) {
        this.cuadrillasCount = cuadrillasCount;
    }

    public int getMaquinasCount() {
        return maquinasCount;
    }

    public void setMaquinasCount(int maquinasCount) {
        this.maquinasCount = maquinasCount;
    }

    public int getTareasCount() {
        return tareasCount;
    }

    public void setTareasCount(int tareasCount) {
        this.tareasCount = tareasCount;
    }

    public int getTrabajadoresCount() {
        return trabajadoresCount;
    }

    public void setTrabajadoresCount(int trabajadoresCount) {
        this.trabajadoresCount = trabajadoresCount;
    }

    public int getAdvertenciasCount() {
        return advertenciasCount;
    }

    public void setAdvertenciasCount(int advertenciasCount) {
        this.advertenciasCount = advertenciasCount;
    }

    public String getPlanJson() {
        return planJson;
    }

    public void setPlanJson(String planJson) {
        this.planJson = planJson;
    }

    public String getAdvertenciasJson() {
        return advertenciasJson;
    }

    public void setAdvertenciasJson(String advertenciasJson) {
        this.advertenciasJson = advertenciasJson;
    }

    public String getCargadoPor() {
        return cargadoPor;
    }

    public void setCargadoPor(String cargadoPor) {
        this.cargadoPor = cargadoPor;
    }

    public OffsetDateTime getCreadoEn() {
        return creadoEn;
    }

    public void setCreadoEn(OffsetDateTime creadoEn) {
        this.creadoEn = creadoEn;
    }
}
