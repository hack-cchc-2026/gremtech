package cl.gremtech.backend.multiempresa;

import cl.gremtech.backend.common.ContratoConstantes;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

@Component
public class TenantSchemaBootstrap {

    private static final Logger log = LoggerFactory.getLogger(TenantSchemaBootstrap.class);

    private final DataSource dataSource;
    private final MultiempresaProperties properties;

    private volatile boolean postgres;
    private volatile boolean inicializado;

    public TenantSchemaBootstrap(DataSource dataSource, MultiempresaProperties properties) {
        this.dataSource = dataSource;
        this.properties = properties;
    }

    @PostConstruct
    public synchronized void bootstrap() {
        if (inicializado) {
            return;
        }
        String esquemaComun = validarNombreEsquema(properties.getEsquemaComun());
        try (Connection conn = dataSource.getConnection()) {
            String productName = conn.getMetaData().getDatabaseProductName();
            this.postgres = productName != null && productName.toLowerCase(Locale.ROOT).contains("postgres");
            log.info(
                    "Bootstrap multiempresa iniciado (motor={}, postgres={}, esquemaComun={}, recrearEnArranque={})",
                    productName,
                    postgres,
                    esquemaComun,
                    properties.isRecrearEsquemasEnArranque()
            );

            try {
                if (properties.isRecrearEsquemasEnArranque()) {
                    dropSchemaSiExiste(conn, esquemaComun);
                    if (properties.getEmpresas() != null) {
                        for (MultiempresaProperties.EmpresaDefinicion emp : properties.getEmpresas()) {
                            String esquemaEmp = validarNombreEsquema(emp.getEsquema());
                            dropSchemaSiExiste(conn, esquemaEmp);
                        }
                    }
                }

                inicializarEsquemaComun(conn, esquemaComun);

                if (properties.getEmpresas() != null) {
                    for (MultiempresaProperties.EmpresaDefinicion emp : properties.getEmpresas()) {
                        String empId = validarEmpresaId(emp.getId());
                        String esquemaEmp = validarNombreEsquema(emp.getEsquema());
                        String nombre = (emp.getNombre() == null || emp.getNombre().isBlank()) ? empId : emp.getNombre().trim();

                        inicializarEsquemaEmpresa(conn, esquemaEmp);
                        upsertEmpresa(conn, esquemaComun, empId, nombre, esquemaEmp);

                        if (emp.getCamaras() != null) {
                            for (String camara : emp.getCamaras()) {
                                if (camara != null && !camara.isBlank()) {
                                    String camId = camara.trim();
                                    String tipo = camId.contains("area") ? "area" : "terreno";
                                    upsertCamaraSiNoExiste(conn, esquemaComun, camId, empId, tipo);
                                }
                            }
                        }
                    }
                }
            } finally {
                resetearEsquema(conn);
            }
            this.inicializado = true;
            log.info("Bootstrap multiempresa completado ({} empresas configuradas)",
                    properties.getEmpresas() == null ? 0 : properties.getEmpresas().size());
        } catch (SQLException ex) {
            throw new IllegalStateException("Error inicializando esquemas multiempresa", ex);
        }
    }

    public boolean isPostgres() {
        return postgres;
    }

    public String getEsquemaComun() {
        return validarNombreEsquema(properties.getEsquemaComun());
    }

    public synchronized void inicializarEsquemaEmpresa(String esquemaRaw) {
        String esquema = validarNombreEsquema(esquemaRaw);
        try (Connection conn = dataSource.getConnection()) {
            try {
                inicializarEsquemaEmpresa(conn, esquema);
            } finally {
                resetearEsquema(conn);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("No se pudo inicializar el esquema de empresa '" + esquema + "'", ex);
        }
    }

    public void aplicarEsquema(Connection conn, String esquemaRaw) throws SQLException {
        String esquema = validarNombreEsquema(esquemaRaw);
        try (Statement stmt = conn.createStatement()) {
            if (postgres) {
                stmt.execute("SET search_path TO " + esquema);
            } else {
                stmt.execute("SET SCHEMA " + esquema);
            }
        }
    }

    public void resetearEsquema(Connection conn) {
        try (Statement stmt = conn.createStatement()) {
            if (postgres) {
                stmt.execute("SET search_path TO public");
            } else {
                stmt.execute("SET SCHEMA PUBLIC");
            }
        } catch (SQLException ex) {
            log.warn("No se pudo resetear el esquema por defecto en la conexion: {}", ex.getMessage());
        }
    }

    public static String validarNombreEsquema(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Nombre de esquema vacio o nulo");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (!ContratoConstantes.SCHEMA_NAME_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Nombre de esquema invalido: " + raw);
        }
        return normalized;
    }

    public static String validarEmpresaId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("ID de empresa vacio o nulo");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ContratoConstantes.EMPRESA_ID_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("ID de empresa invalido: " + raw);
        }
        return normalized;
    }

    private void dropSchemaSiExiste(Connection conn, String esquema) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("DROP SCHEMA IF EXISTS " + esquema + " CASCADE");
        }
    }

    private void inicializarEsquemaComun(Connection conn, String esquemaComun) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE SCHEMA IF NOT EXISTS " + esquemaComun);
        }
        aplicarEsquema(conn, esquemaComun);
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS empresas (
                        id VARCHAR(32) PRIMARY KEY,
                        nombre VARCHAR(200) NOT NULL,
                        esquema VARCHAR(64) NOT NULL UNIQUE,
                        activa BOOLEAN NOT NULL DEFAULT TRUE,
                        creada_en TIMESTAMP WITH TIME ZONE NOT NULL
                    )
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS camaras_empresa (
                        camara_id VARCHAR(120) PRIMARY KEY,
                        empresa_id VARCHAR(32) NOT NULL,
                        tipo VARCHAR(32),
                        registrada_en TIMESTAMP WITH TIME ZONE NOT NULL
                    )
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS normativa_rag (
                        id VARCHAR(64) PRIMARY KEY,
                        norma VARCHAR(120) NOT NULL,
                        articulo VARCHAR(64),
                        titulo VARCHAR(255),
                        contenido TEXT NOT NULL,
                        fuente_url VARCHAR(500),
                        creado_en TIMESTAMP WITH TIME ZONE NOT NULL
                    )
                    """);
        }
        sembrarNormativaBaseSiVacia(conn, esquemaComun);
    }

    private void sembrarNormativaBaseSiVacia(Connection conn, String esquemaComun) throws SQLException {
        String countSql = "SELECT COUNT(*) FROM " + esquemaComun + ".normativa_rag";
        try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery(countSql)) {
            if (rs.next() && rs.getLong(1) > 0) {
                return;
            }
        }
        String insertSql = """
                INSERT INTO %s.normativa_rag (id, norma, articulo, titulo, contenido, fuente_url, creado_en)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """.formatted(esquemaComun);
        Timestamp ahora = Timestamp.from(Instant.now());
        try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
            insertarNorma(ps, "DS594-ART53", "DS 594", "art. 53",
                    "Elementos de Proteccion Personal (EPP)",
                    "El empleador debera proporcionar a sus trabajadores, libres de costo, los elementos de proteccion personal adecuados al riesgo a cubrir y el adiestramiento necesario para su correcto empleo, debiendo ademas mantenerlos en perfecto estado de funcionamiento. El trabajador debera usarlos en forma permanente mientras se encuentre expuesto al riesgo.",
                    "https://www.bcn.cl/leychile/navegar?idNorma=167766", ahora);
            insertarNorma(ps, "LEY16744-ART66", "Ley 16.744", "art. 66",
                    "Deber de prevencion de riesgos profesionales",
                    "Norma sobre accidentes del trabajo y enfermedades profesionales: establece las obligaciones de prevencion, gestion de comites paritarios y departamentos de prevencion de riesgos en empresas y obras.",
                    "https://www.bcn.cl/leychile/navegar?idNorma=28650", ahora);
            insertarNorma(ps, "DS594-ART54", "DS 594", "art. 54",
                    "Certificacion de calidad de EPP",
                    "Los elementos de proteccion personal usados en los lugares de trabajo, sean estos de procedencia nacional o extranjera, deberan cumplir con las normas y exigencias de calidad que rijan a tales articulos segun su naturaleza.",
                    "https://www.bcn.cl/leychile/navegar?idNorma=167766", ahora);
            ps.executeBatch();
        }
    }

    private void insertarNorma(
            PreparedStatement ps,
            String id,
            String norma,
            String articulo,
            String titulo,
            String contenido,
            String url,
            Timestamp ahora
    ) throws SQLException {
        ps.setString(1, id);
        ps.setString(2, norma);
        ps.setString(3, articulo);
        ps.setString(4, titulo);
        ps.setString(5, contenido);
        ps.setString(6, url);
        ps.setTimestamp(7, ahora);
        ps.addBatch();
    }

    private void upsertEmpresa(
            Connection conn,
            String esquemaComun,
            String id,
            String nombre,
            String esquema
    ) throws SQLException {
        String checkSql = "SELECT COUNT(*) FROM " + esquemaComun + ".empresas WHERE id = ?";
        boolean existe;
        try (PreparedStatement ps = conn.prepareStatement(checkSql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                existe = rs.next() && rs.getLong(1) > 0;
            }
        }
        if (existe) {
            String updateSql = "UPDATE " + esquemaComun + ".empresas SET nombre = ?, esquema = ?, activa = TRUE WHERE id = ?";
            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, nombre);
                ps.setString(2, esquema);
                ps.setString(3, id);
                ps.executeUpdate();
            }
        } else {
            String insertSql = "INSERT INTO " + esquemaComun + ".empresas (id, nombre, esquema, activa, creada_en) VALUES (?, ?, ?, TRUE, ?)";
            try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                ps.setString(1, id);
                ps.setString(2, nombre);
                ps.setString(3, esquema);
                ps.setTimestamp(4, Timestamp.from(Instant.now()));
                ps.executeUpdate();
            }
        }
    }

    private void upsertCamaraSiNoExiste(
            Connection conn,
            String esquemaComun,
            String camaraId,
            String empresaId,
            String tipo
    ) throws SQLException {
        String checkSql = "SELECT COUNT(*) FROM " + esquemaComun + ".camaras_empresa WHERE camara_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(checkSql)) {
            ps.setString(1, camaraId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getLong(1) > 0) {
                    return;
                }
            }
        }
        String insertSql = "INSERT INTO " + esquemaComun + ".camaras_empresa (camara_id, empresa_id, tipo, registrada_en) VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
            ps.setString(1, camaraId);
            ps.setString(2, empresaId);
            ps.setString(3, tipo);
            ps.setTimestamp(4, Timestamp.from(Instant.now()));
            ps.executeUpdate();
        }
    }

    private void inicializarEsquemaEmpresa(Connection conn, String esquema) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE SCHEMA IF NOT EXISTS " + esquema);
        }
        aplicarEsquema(conn, esquema);
        try (Statement stmt = conn.createStatement()) {
            // 1. trabajadores
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS trabajadores (
                        id VARCHAR(255) PRIMARY KEY,
                        alias VARCHAR(255),
                        rol VARCHAR(255),
                        cuadrilla VARCHAR(255),
                        consentimiento BOOLEAN NOT NULL,
                        firmado_por VARCHAR(255),
                        alcance_consentimiento VARCHAR(255),
                        fecha_consentimiento DATE,
                        valido_hasta DATE,
                        alias_alternativos_json TEXT,
                        revocado_en TIMESTAMP WITH TIME ZONE,
                        motivo_revocacion VARCHAR(255),
                        version_consentimiento VARCHAR(255),
                        creado_en TIMESTAMP WITH TIME ZONE,
                        actualizado_en TIMESTAMP WITH TIME ZONE
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_trabajadores_consentimiento ON trabajadores (consentimiento)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_trabajadores_rol ON trabajadores (rol)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_trabajadores_cuadrilla ON trabajadores (cuadrilla)");

            // 2. consentimiento_historial
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS consentimiento_historial (
                        id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                        trabajador_id VARCHAR(255),
                        accion VARCHAR(255),
                        firmado_por VARCHAR(255),
                        alcance TEXT,
                        fecha_consentimiento DATE,
                        version_texto VARCHAR(255),
                        motivo TEXT,
                        actor VARCHAR(255),
                        ts TIMESTAMP WITH TIME ZONE
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_consentimiento_hist_trab ON consentimiento_historial (trabajador_id)");

            // 3. planes_obra
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS planes_obra (
                        id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                        version INTEGER,
                        obra_id VARCHAR(255),
                        obra_nombre VARCHAR(255),
                        fecha_plan DATE,
                        origen VARCHAR(255),
                        nombre_archivo VARCHAR(255),
                        checksum_sha256 VARCHAR(64),
                        activo BOOLEAN NOT NULL,
                        zonas_count INTEGER NOT NULL,
                        cuadrillas_count INTEGER NOT NULL,
                        maquinas_count INTEGER NOT NULL,
                        tareas_count INTEGER NOT NULL,
                        trabajadores_count INTEGER NOT NULL,
                        advertencias_count INTEGER NOT NULL,
                        plan_json TEXT,
                        advertencias_json TEXT,
                        cargado_por VARCHAR(255),
                        creado_en TIMESTAMP WITH TIME ZONE
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_planes_obra_activo ON planes_obra (activo)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_planes_obra_obra_id ON planes_obra (obra_id)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_planes_obra_creado_en ON planes_obra (creado_en)");

            // 4. observaciones
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS observaciones (
                        id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                        ts TIMESTAMP WITH TIME ZONE,
                        fecha DATE,
                        hora INTEGER,
                        camara VARCHAR(255),
                        fuente VARCHAR(255),
                        zona VARCHAR(255),
                        fps DOUBLE PRECISION,
                        personas_count INTEGER NOT NULL,
                        no_identificadas INTEGER NOT NULL,
                        sin_casco INTEGER NOT NULL,
                        sin_chaleco INTEGER NOT NULL,
                        cerca_de_peligro INTEGER NOT NULL,
                        temperatura_c DOUBLE PRECISION,
                        humedad DOUBLE PRECISION,
                        payload_json TEXT
                    )
                    """);

            // 5. observaciones_area
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS observaciones_area (
                        id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                        ts TIMESTAMP WITH TIME ZONE,
                        fecha DATE,
                        hora INTEGER,
                        camara VARCHAR(255),
                        fuente VARCHAR(255),
                        zona VARCHAR(255),
                        fps DOUBLE PRECISION,
                        personas_count INTEGER NOT NULL,
                        maquinaria_json TEXT,
                        peligros_json TEXT,
                        altura_persona_px DOUBLE PRECISION,
                        detalle_suficiente BOOLEAN NOT NULL,
                        payload_json TEXT
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_obs_area_zona_ts ON observaciones_area (zona, ts)");

            // 6. alertas
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS alertas (
                        id VARCHAR(255) PRIMARY KEY,
                        codigo VARCHAR(255),
                        zona VARCHAR(255),
                        severidad VARCHAR(255),
                        track INTEGER,
                        trabajador VARCHAR(255),
                        rol VARCHAR(255),
                        mensaje TEXT,
                        destinatarios_json TEXT,
                        falso_positivo BOOLEAN NOT NULL,
                        motivo_falso_positivo TEXT,
                        escena_id VARCHAR(255),
                        faltantes_json TEXT,
                        ts TIMESTAMP WITH TIME ZONE
                    )
                    """);
            stmt.execute("ALTER TABLE alertas ADD COLUMN IF NOT EXISTS faltantes_json TEXT");
            stmt.execute("ALTER TABLE alertas ADD COLUMN IF NOT EXISTS plan_accion_json TEXT");

            // 7. escenas
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS escenas (
                        id VARCHAR(255) PRIMARY KEY,
                        ts TIMESTAMP WITH TIME ZONE,
                        fecha DATE,
                        zona VARCHAR(255),
                        hora INTEGER,
                        camara VARCHAR(255),
                        fuente VARCHAR(255),
                        ancho INTEGER,
                        alto INTEGER,
                        fondo_jpg TEXT,
                        profundidad_png TEXT,
                        profundidad_ancho INTEGER,
                        profundidad_alto INTEGER,
                        modelo_profundidad VARCHAR(255),
                        peligros_json TEXT,
                        estado VARCHAR(255),
                        motivo TEXT,
                        alerta_id VARCHAR(255),
                        es_ejemplo BOOLEAN NOT NULL
                    )
                    """);

            // 8. recomendaciones
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS recomendaciones (
                        id VARCHAR(255) PRIMARY KEY,
                        estado VARCHAR(255),
                        origen VARCHAR(255),
                        alerta_id VARCHAR(255),
                        escenario_id VARCHAR(255),
                        resumen TEXT,
                        explicacion TEXT,
                        escenario_json TEXT,
                        citas_json TEXT,
                        modelo VARCHAR(255),
                        costo_usd DOUBLE PRECISION,
                        es_ejemplo BOOLEAN NOT NULL,
                        motivo_decision TEXT,
                        usuario_decision VARCHAR(255),
                        creada_en TIMESTAMP WITH TIME ZONE,
                        decidida_en TIMESTAMP WITH TIME ZONE
                    )
                    """);

            // 9. instrucciones
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS instrucciones (
                        id VARCHAR(255) PRIMARY KEY,
                        recomendacion_id VARCHAR(255),
                        accion VARCHAR(255),
                        zona VARCHAR(255),
                        desde VARCHAR(255),
                        hasta VARCHAR(255),
                        roles_permitidos_json TEXT,
                        motivo TEXT,
                        origen VARCHAR(255),
                        destinatarios_json TEXT,
                        mensaje_voz TEXT,
                        estado VARCHAR(255),
                        camara_acuse VARCHAR(255),
                        acuse_ts TIMESTAMP WITH TIME ZONE,
                        enviada_ts TIMESTAMP WITH TIME ZONE,
                        prioridad VARCHAR(32),
                        hallazgos_json TEXT
                    )
                    """);
            stmt.execute("ALTER TABLE instrucciones ADD COLUMN IF NOT EXISTS prioridad VARCHAR(32)");
            stmt.execute("ALTER TABLE instrucciones ADD COLUMN IF NOT EXISTS hallazgos_json TEXT");

            // 10. restricciones
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS restricciones (
                        id VARCHAR(255) PRIMARY KEY,
                        instruccion_id VARCHAR(255),
                        zona VARCHAR(255),
                        desde VARCHAR(255),
                        hasta VARCHAR(255),
                        roles_permitidos_json TEXT,
                        motivo TEXT,
                        origen VARCHAR(255),
                        activa BOOLEAN NOT NULL,
                        creada_en TIMESTAMP WITH TIME ZONE
                    )
                    """);

            // 11. epp_por_rol
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS epp_por_rol (
                        rol VARCHAR(64) PRIMARY KEY,
                        prendas_json TEXT NOT NULL,
                        tipo VARCHAR(32) NOT NULL,
                        aviso TEXT,
                        actualizado_en TIMESTAMP WITH TIME ZONE
                    )
                    """);

            // 12. mensajes_agente
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS mensajes_agente (
                        id VARCHAR(64) PRIMARY KEY,
                        ts TIMESTAMP WITH TIME ZONE NOT NULL,
                        fecha DATE NOT NULL,
                        de_actor VARCHAR(32) NOT NULL,
                        para_actor VARCHAR(32) NOT NULL,
                        accion VARCHAR(64) NOT NULL,
                        zona VARCHAR(64),
                        texto TEXT NOT NULL,
                        instruccion_id VARCHAR(64),
                        alerta_id VARCHAR(64),
                        recomendacion_id VARCHAR(64),
                        modelo VARCHAR(120),
                        es_ejemplo BOOLEAN NOT NULL DEFAULT FALSE
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_mensajes_agente_fecha_ts ON mensajes_agente (fecha, ts)");

            // 13. auditoria_herramientas
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS auditoria_herramientas (
                        id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                        empresa_id VARCHAR(32) NOT NULL,
                        herramienta VARCHAR(120) NOT NULL,
                        entrada_resumida TEXT,
                        resultado VARCHAR(32) NOT NULL,
                        detalle_resultado TEXT,
                        costo_usd DOUBLE PRECISION,
                        duracion_ms BIGINT,
                        sospecha_inyeccion BOOLEAN NOT NULL DEFAULT FALSE,
                        ts TIMESTAMP WITH TIME ZONE NOT NULL
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_auditoria_herr_ts ON auditoria_herramientas (ts)");

            // 14. planos (lecturas de planos con Claude, contrato v1.4 4c; sin el archivo, solo su SHA-256)
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS planos (
                        id VARCHAR(255) PRIMARY KEY,
                        estado VARCHAR(255),
                        archivo VARCHAR(255),
                        media_type VARCHAR(255),
                        paginas INTEGER,
                        checksum_sha256 VARCHAR(255),
                        zonas_json TEXT,
                        advertencias_json TEXT,
                        modelo VARCHAR(255),
                        costo_usd DOUBLE PRECISION,
                        creado_en TIMESTAMP WITH TIME ZONE,
                        confirmado_por VARCHAR(255),
                        confirmado_en TIMESTAMP WITH TIME ZONE,
                        zonas_confirmadas_json TEXT,
                        plan_id BIGINT,
                        plan_version INTEGER
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_planos_creado_en ON planos (creado_en)");
        }
    }
}
