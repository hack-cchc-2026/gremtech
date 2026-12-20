package cl.gremtech.backend.multiempresa;

import cl.gremtech.backend.common.AccesoDenegadoEmpresaException;
import cl.gremtech.backend.common.ContratoConstantes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Component
public class EmpresaWebSocketHandshakeInterceptor implements HandshakeInterceptor {

    private static final Logger log = LoggerFactory.getLogger(EmpresaWebSocketHandshakeInterceptor.class);

    private final EmpresaRegistryService empresaRegistryService;
    private final MultiempresaProperties properties;

    public EmpresaWebSocketHandshakeInterceptor(
            EmpresaRegistryService empresaRegistryService,
            MultiempresaProperties properties
    ) {
        this.empresaRegistryService = empresaRegistryService;
        this.properties = properties;
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes
    ) {
        Map<String, String> params;
        try {
            params = parseQueryParams(request.getURI());
        } catch (IllegalArgumentException ex) {
            log.warn("Handshake WS rechazado por query string invalido: {}", ex.getMessage());
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }

        String empresa = normalizarTextoOpcional(params.get("empresa"));
        if (empresa == null) {
            empresa = normalizarTextoOpcional(request.getHeaders().getFirst(ContratoConstantes.HEADER_EMPRESA));
        }

        TenantInfo tenant;
        if (empresa == null) {
            if (properties.isEstricto()) {
                log.debug("Handshake WS rechazado: falta empresa en modo estricto");
                response.setStatusCode(HttpStatus.BAD_REQUEST);
                return false;
            }
            tenant = empresaRegistryService.obtenerEmpresaDefecto();
        } else {
            Optional<TenantInfo> tenantOpt = empresaRegistryService.buscarPorId(empresa);
            if (tenantOpt.isEmpty()) {
                log.debug("Handshake WS rechazado: empresa no encontrada '{}'", empresa);
                response.setStatusCode(HttpStatus.NOT_FOUND);
                return false;
            }
            tenant = tenantOpt.get();
        }

        String camara = normalizarTextoOpcional(params.get("camara"));
        if (camara != null) {
            try {
                empresaRegistryService.validarORegistrarCamara(camara, tenant.empresaId());
            } catch (AccesoDenegadoEmpresaException ex) {
                log.warn(
                        "Handshake WS rechazado por camara '{}' en empresa '{}': {}",
                        camara,
                        tenant.empresaId(),
                        ex.getMessage()
                );
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
        }

        attributes.put("empresaId", tenant.empresaId());
        attributes.put("esquema", tenant.esquema());
        attributes.put("nombreEmpresa", tenant.nombre());
        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception
    ) {
        // Sin accion posterior
    }

    private Map<String, String> parseQueryParams(URI uri) {
        if (uri == null) {
            return Map.of();
        }
        String rawQuery = uri.getRawQuery();
        if (rawQuery == null || rawQuery.isBlank()) {
            return Map.of();
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isBlank()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String rawKey = idx >= 0 ? pair.substring(0, idx) : pair;
            String rawValue = idx >= 0 ? pair.substring(idx + 1) : "";
            String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8);
            String value = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
            params.put(key, value);
        }
        return params;
    }

    private String normalizarTextoOpcional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }
}
