package cl.gremtech.backend.clima;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/clima")
public class ClimaController {

    private final ClimaService climaService;

    public ClimaController(ClimaService climaService) {
        this.climaService = climaService;
    }

    @GetMapping
    public Map<String, Object> obtenerClima(@RequestParam(required = false) String fecha) {
        return climaService.obtenerResumenClima(fecha);
    }

    @PostMapping("/manual")
    public Map<String, Object> registrarOverrideManual(@RequestBody ClimaManualRequest request) {
        return climaService.registrarOverrideManual(request);
    }

    @DeleteMapping("/manual")
    public Map<String, Object> limpiarOverrideManual() {
        return climaService.limpiarOverrideManual();
    }

    @PostMapping("/refrescar")
    public Map<String, Object> refrescarPronostico(@RequestParam(required = false) String fecha) {
        return climaService.refrescarPronostico(fecha);
    }
}
