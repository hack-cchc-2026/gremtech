package cl.gremtech.backend.config;

import cl.gremtech.backend.multiempresa.EmpresaWebSocketHandshakeInterceptor;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final ObraWebSocketHandler obraWebSocketHandler;
    private final EmpresaWebSocketHandshakeInterceptor empresaWebSocketHandshakeInterceptor;

    public WebSocketConfig(
            ObraWebSocketHandler obraWebSocketHandler,
            EmpresaWebSocketHandshakeInterceptor empresaWebSocketHandshakeInterceptor
    ) {
        this.obraWebSocketHandler = obraWebSocketHandler;
        this.empresaWebSocketHandshakeInterceptor = empresaWebSocketHandshakeInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(obraWebSocketHandler, "/ws/obra")
                .addInterceptors(empresaWebSocketHandshakeInterceptor)
                .setAllowedOriginPatterns("*");
    }
}
