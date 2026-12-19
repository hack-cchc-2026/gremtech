package cl.gremtech.backend.multiempresa;

import org.hibernate.engine.jdbc.connections.spi.MultiTenantConnectionProvider;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

@Component
public class SchemaMultiTenantConnectionProvider implements MultiTenantConnectionProvider<String> {

    private final DataSource dataSource;
    private final TenantSchemaBootstrap bootstrap;
    private final EmpresaRegistryService empresaRegistryService;

    public SchemaMultiTenantConnectionProvider(
            DataSource dataSource,
            TenantSchemaBootstrap bootstrap,
            EmpresaRegistryService empresaRegistryService
    ) {
        this.dataSource = dataSource;
        this.bootstrap = bootstrap;
        this.empresaRegistryService = empresaRegistryService;
    }

    @Override
    public Connection getAnyConnection() throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            bootstrap.aplicarEsquema(connection, empresaRegistryService.getEsquemaDefecto());
            return connection;
        } catch (SQLException | RuntimeException ex) {
            cerrarSilenciosamente(connection);
            throw ex;
        }
    }

    @Override
    public void releaseAnyConnection(Connection connection) throws SQLException {
        try {
            bootstrap.resetearEsquema(connection);
        } finally {
            connection.close();
        }
    }

    @Override
    public Connection getConnection(String tenantIdentifier) throws SQLException {
        String esquema = (tenantIdentifier == null || tenantIdentifier.isBlank())
                ? empresaRegistryService.getEsquemaDefecto()
                : tenantIdentifier.trim().toLowerCase();
        if (!empresaRegistryService.esEsquemaValido(esquema)) {
            throw new SQLException("Esquema de empresa no autorizado o desconocido: " + tenantIdentifier);
        }
        Connection connection = dataSource.getConnection();
        try {
            bootstrap.aplicarEsquema(connection, esquema);
            return connection;
        } catch (SQLException | RuntimeException ex) {
            cerrarSilenciosamente(connection);
            throw ex;
        }
    }

    @Override
    public void releaseConnection(String tenantIdentifier, Connection connection) throws SQLException {
        try {
            bootstrap.resetearEsquema(connection);
        } finally {
            connection.close();
        }
    }

    @Override
    public boolean supportsAggressiveRelease() {
        return false;
    }

    @Override
    public boolean isUnwrappableAs(Class<?> unwrapType) {
        return false;
    }

    @Override
    public <T> T unwrap(Class<T> unwrapType) {
        return null;
    }

    private void cerrarSilenciosamente(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Conexion no recuperable
        }
    }
}
