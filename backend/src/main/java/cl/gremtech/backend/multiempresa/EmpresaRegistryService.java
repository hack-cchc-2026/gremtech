package cl.gremtech.backend.multiempresa;

import cl.gremtech.backend.common.AccesoDenegadoEmpresaException;
import cl.gremtech.backend.common.ConflictoRecursoException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class EmpresaRegistryService {

    private static final Logger log = LoggerFactory.getLogger(EmpresaRegistryService.class);

    private final JdbcTemplate jdbcTemplate;
    private final TenantSchemaBootstrap bootstrap;
    private final MultiempresaProperties properties;

    private final ConcurrentHashMap<String, TenantInfo> empresasPorId = new ConcurrentHashMap<>();
    private final Set<String> esquemasValidos = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, String> camaraAEmpresaCache = new ConcurrentHashMap<>();
    private final Object camaraLock = new Object();

    public EmpresaRegistryService(
            JdbcTemplate jdbcTemplate,
            TenantSchemaBootstrap bootstrap,
            MultiempresaProperties properties
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.bootstrap = bootstrap;
        this.properties = properties;
    }

    @PostConstruct
    public synchronized void cargarDesdeBd() {
        bootstrap.bootstrap();
        String comun = bootstrap.getEsquemaComun();

        empresasPorId.clear();
        esquemasValidos.clear();
        List<TenantInfo> empresas = jdbcTemplate.query(
                "SELECT id, esquema, nombre FROM " + comun + ".empresas WHERE activa = TRUE ORDER BY id ASC",
                (rs, rowNum) -> new TenantInfo(
                        rs.getString("id"),
                        rs.getString("esquema"),
                        rs.getString("nombre")
                )
        );
        for (TenantInfo info : empresas) {
            empresasPorId.put(info.empresaId(), info);
            esquemasValidos.add(info.esquema());
        }

        camaraAEmpresaCache.clear();
        jdbcTemplate.query(
                "SELECT camara_id, empresa_id FROM " + comun + ".camaras_empresa",
                rs -> {
                    camaraAEmpresaCache.put(rs.getString("camara_id"), rs.getString("empresa_id"));
                }
        );

        log.info(
                "Registro multiempresa cargado: {} empresas, {} camaras",
                empresasPorId.size(),
                camaraAEmpresaCache.size()
        );
    }

    public List<TenantInfo> listarEmpresas() {
        if (empresasPorId.isEmpty()) {
            cargarDesdeBd();
        }
        return empresasPorId.values().stream()
                .sorted(Comparator.comparing(TenantInfo::empresaId))
                .toList();
    }

    public Optional<TenantInfo> buscarPorId(String empresaIdRaw) {
        if (empresaIdRaw == null || empresaIdRaw.isBlank()) {
            return Optional.empty();
        }
        String normalizado = empresaIdRaw.trim().toUpperCase(Locale.ROOT);
        TenantInfo cached = empresasPorId.get(normalizado);
        if (cached != null) {
            return Optional.of(cached);
        }
        String comun = bootstrap.getEsquemaComun();
        List<TenantInfo> rows = jdbcTemplate.query(
                "SELECT id, esquema, nombre FROM " + comun + ".empresas WHERE id = ? AND activa = TRUE",
                (rs, rowNum) -> new TenantInfo(
                        rs.getString("id"),
                        rs.getString("esquema"),
                        rs.getString("nombre")
                ),
                normalizado
        );
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        TenantInfo info = rows.getFirst();
        empresasPorId.put(info.empresaId(), info);
        esquemasValidos.add(info.esquema());
        return Optional.of(info);
    }

    public TenantInfo obtenerEmpresaDefecto() {
        String defectoId = properties.getEmpresaDefecto();
        return buscarPorId(defectoId)
                .orElseGet(() -> listarEmpresas().stream()
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("No hay empresas registradas en comun.empresas")));
    }

    public TenantInfo obtenerTenantActual() {
        TenantInfo actual = TenantContext.get();
        return actual != null ? actual : obtenerEmpresaDefecto();
    }

    public String getEsquemaDefecto() {
        return obtenerEmpresaDefecto().esquema();
    }

    public boolean esEsquemaValido(String esquemaRaw) {
        if (esquemaRaw == null || esquemaRaw.isBlank()) {
            return false;
        }
        String normalized;
        try {
            normalized = TenantSchemaBootstrap.validarNombreEsquema(esquemaRaw);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        return esquemasValidos.contains(normalized);
    }

    public synchronized TenantInfo registrarEmpresaDinamica(String idRaw, String nombreRaw, String esquemaRaw) {
        String id = TenantSchemaBootstrap.validarEmpresaId(idRaw);
        String esquema = TenantSchemaBootstrap.validarNombreEsquema(esquemaRaw);
        String nombre = (nombreRaw == null || nombreRaw.isBlank()) ? id : nombreRaw.trim();
        String comun = bootstrap.getEsquemaComun();

        Optional<TenantInfo> existente = buscarPorId(id);
        if (existente.isPresent()) {
            throw new ConflictoRecursoException("Ya existe una empresa registrada con id: " + id);
        }
        if (esquemasValidos.contains(esquema)) {
            throw new ConflictoRecursoException("Ya existe una empresa usando el esquema: " + esquema);
        }

        bootstrap.inicializarEsquemaEmpresa(esquema);
        jdbcTemplate.update(
                "INSERT INTO " + comun + ".empresas (id, nombre, esquema, activa, creada_en) VALUES (?, ?, ?, TRUE, ?)",
                id,
                nombre,
                esquema,
                Timestamp.from(Instant.now())
        );

        TenantInfo info = new TenantInfo(id, esquema, nombre);
        empresasPorId.put(id, info);
        esquemasValidos.add(esquema);
        log.info("Empresa dinamica registrada: {} -> esquema {}", id, esquema);
        return info;
    }

    public void validarORegistrarCamara(String camaraIdRaw, String empresaIdActual) {
        if (camaraIdRaw == null || camaraIdRaw.isBlank()) {
            return;
        }
        String camaraId = camaraIdRaw.trim();
        String empresaActual = empresaIdActual != null && !empresaIdActual.isBlank()
                ? empresaIdActual.trim().toUpperCase(Locale.ROOT)
                : obtenerTenantActual().empresaId();

        String duena = camaraAEmpresaCache.get(camaraId);
        if (duena != null) {
            if (!duena.equals(empresaActual)) {
                throw new AccesoDenegadoEmpresaException(
                        "CAMARA_OTRA_EMPRESA",
                        "La camara '" + camaraId + "' no pertenece a la empresa de la sesion"
                );
            }
            return;
        }

        synchronized (camaraLock) {
            String comun = bootstrap.getEsquemaComun();
            List<String> rows = jdbcTemplate.query(
                    "SELECT empresa_id FROM " + comun + ".camaras_empresa WHERE camara_id = ?",
                    (rs, rowNum) -> rs.getString("empresa_id"),
                    camaraId
            );
            if (!rows.isEmpty()) {
                String owner = rows.getFirst();
                camaraAEmpresaCache.put(camaraId, owner);
                if (!owner.equals(empresaActual)) {
                    throw new AccesoDenegadoEmpresaException(
                            "CAMARA_OTRA_EMPRESA",
                            "La camara '" + camaraId + "' no pertenece a la empresa de la sesion"
                    );
                }
                return;
            }

            if (properties.isCamarasSoloRegistradas()) {
                throw new AccesoDenegadoEmpresaException(
                        "CAMARA_NO_REGISTRADA",
                        "La camara '" + camaraId + "' no esta registrada para esta empresa"
                );
            }

            String tipo = camaraId.contains("area") ? "area" : "terreno";
            jdbcTemplate.update(
                    "INSERT INTO " + comun + ".camaras_empresa (camara_id, empresa_id, tipo, registrada_en) VALUES (?, ?, ?, ?)",
                    camaraId,
                    empresaActual,
                    tipo,
                    Timestamp.from(Instant.now())
            );
            camaraAEmpresaCache.put(camaraId, empresaActual);
        }
    }

    public Map<String, Object> registrarCamaraParaEmpresa(String empresaIdRaw, String camaraIdRaw, String tipoRaw) {
        TenantInfo empresa = buscarPorId(empresaIdRaw)
                .orElseThrow(() -> new RecursoNoEncontradoException("Empresa no encontrada: " + empresaIdRaw));
        if (camaraIdRaw == null || camaraIdRaw.isBlank()) {
            throw new IllegalArgumentException("El campo 'camara' es obligatorio");
        }
        String camaraId = camaraIdRaw.trim();
        String tipo = (tipoRaw == null || tipoRaw.isBlank())
                ? (camaraId.contains("area") ? "area" : "terreno")
                : tipoRaw.trim();

        synchronized (camaraLock) {
            String comun = bootstrap.getEsquemaComun();
            List<String> rows = jdbcTemplate.query(
                    "SELECT empresa_id FROM " + comun + ".camaras_empresa WHERE camara_id = ?",
                    (rs, rowNum) -> rs.getString("empresa_id"),
                    camaraId
            );
            if (!rows.isEmpty()) {
                String owner = rows.getFirst();
                camaraAEmpresaCache.put(camaraId, owner);
                if (!owner.equals(empresa.empresaId())) {
                    throw new ConflictoRecursoException("La camara ya esta registrada en otra empresa");
                }
                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("camara", camaraId);
                resp.put("empresa_id", empresa.empresaId());
                resp.put("tipo", tipo);
                resp.put("ya_registrada", true);
                return resp;
            }
            Instant ahora = Instant.now();
            jdbcTemplate.update(
                    "INSERT INTO " + comun + ".camaras_empresa (camara_id, empresa_id, tipo, registrada_en) VALUES (?, ?, ?, ?)",
                    camaraId,
                    empresa.empresaId(),
                    tipo,
                    Timestamp.from(ahora)
            );
            camaraAEmpresaCache.put(camaraId, empresa.empresaId());

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("camara", camaraId);
            resp.put("empresa_id", empresa.empresaId());
            resp.put("tipo", tipo);
            resp.put("ya_registrada", false);
            return resp;
        }
    }

    public List<Map<String, Object>> listarCamarasDeEmpresa(String empresaIdRaw) {
        TenantInfo empresa = buscarPorId(empresaIdRaw)
                .orElseThrow(() -> new RecursoNoEncontradoException("Empresa no encontrada: " + empresaIdRaw));
        String comun = bootstrap.getEsquemaComun();
        return jdbcTemplate.query(
                "SELECT camara_id, tipo, registrada_en FROM " + comun + ".camaras_empresa WHERE empresa_id = ? ORDER BY camara_id ASC",
                (rs, rowNum) -> {
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("camara", rs.getString("camara_id"));
                    map.put("tipo", rs.getString("tipo"));
                    Timestamp ts = rs.getTimestamp("registrada_en");
                    map.put("registrada_en", ts == null ? null : ts.toInstant().toString());
                    return map;
                },
                empresa.empresaId()
        );
    }
}
