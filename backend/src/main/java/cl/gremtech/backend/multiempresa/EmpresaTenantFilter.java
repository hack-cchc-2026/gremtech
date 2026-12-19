package cl.gremtech.backend.multiempresa;

import cl.gremtech.backend.common.ApiErrorResponse;
import cl.gremtech.backend.common.ContratoConstantes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class EmpresaTenantFilter extends OncePerRequestFilter {

    private final EmpresaRegistryService empresaRegistryService;
    private final MultiempresaProperties properties;
    private final ObjectMapper objectMapper;

    public EmpresaTenantFilter(
            EmpresaRegistryService empresaRegistryService,
            MultiempresaProperties properties,
            ObjectMapper objectMapper
    ) {
        this.empresaRegistryService = empresaRegistryService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = resolverRuta(request);
        String headerRaw = request.getHeader(ContratoConstantes.HEADER_EMPRESA);
        String header = (headerRaw == null || headerRaw.isBlank()) ? null : headerRaw.trim();

        TenantInfo tenant;
        if (header != null) {
            Optional<TenantInfo> encontrada = empresaRegistryService.buscarPorId(header);
            if (encontrada.isEmpty()) {
                escribirError(
                        response,
                        HttpStatus.NOT_FOUND,
                        "EMPRESA_NO_ENCONTRADA",
                        "Empresa no encontrada: " + header
                );
                return;
            }
            tenant = encontrada.get();
        } else {
            if (properties.isEstricto() && !esRutaExenta(path)) {
                escribirError(
                        response,
                        HttpStatus.BAD_REQUEST,
                        "EMPRESA_REQUERIDA",
                        "La cabecera X-Empresa es obligatoria en modo multiempresa estricto"
                );
                return;
            }
            tenant = empresaRegistryService.obtenerEmpresaDefecto();
        }

        TenantContext.set(tenant);
        response.setHeader(ContratoConstantes.HEADER_EMPRESA, tenant.empresaId());
        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private String resolverRuta(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri == null ? "" : uri;
    }

    private boolean esRutaExenta(String path) {
        if (path == null || path.isEmpty()) {
            return true;
        }
        return path.equals("/api/empresas")
                || path.startsWith("/actuator")
                || path.startsWith("/ws/")
                || path.equals("/ws")
                || path.equals("/ws-web.html")
                || path.equals("/ws-movil.html")
                || path.equals("/error")
                || path.equals("/favicon.ico");
    }

    private void escribirError(
            HttpServletResponse response,
            HttpStatus status,
            String codigo,
            String mensaje
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ApiErrorResponse error = ApiErrorResponse.of(codigo, mensaje, List.of());
        response.getWriter().write(objectMapper.writeValueAsString(error));
    }
}
