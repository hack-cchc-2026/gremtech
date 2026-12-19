package cl.gremtech.backend.ws;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/ws")
public class WsStatusController {

    private final ObraWebSocketHandler obraWebSocketHandler;

    public WsStatusController(ObraWebSocketHandler obraWebSocketHandler) {
        this.obraWebSocketHandler = obraWebSocketHandler;
    }

    @GetMapping("/estado")
    public Map<String, Object> obtenerEstado() {
        return obraWebSocketHandler.getEstado();
    }
}
