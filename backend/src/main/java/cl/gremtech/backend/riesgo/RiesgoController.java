package cl.gremtech.backend.riesgo;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/riesgo")
public class RiesgoController {

    private final RiesgoRealtimeService riesgoRealtimeService;

    public RiesgoController(RiesgoRealtimeService riesgoRealtimeService) {
        this.riesgoRealtimeService = riesgoRealtimeService;
    }

    @GetMapping
    public Map<String, Object> obtenerRiesgo(@RequestParam(required = false) String fecha) {
        return riesgoRealtimeService.obtenerRiesgoVigente(fecha);
    }
}
