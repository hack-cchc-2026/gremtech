package cl.gremtech.backend.riesgo;

import cl.gremtech.backend.plan.PlanActivoStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/riesgo")
public class RiesgoController {

    private final MotorClient motorClient;
    private final PlanActivoStore planActivoStore;

    public RiesgoController(MotorClient motorClient, PlanActivoStore planActivoStore) {
        this.motorClient = motorClient;
        this.planActivoStore = planActivoStore;
    }

    @GetMapping
    public Map<String, Object> obtenerRiesgo(@RequestParam(required = false) String fecha) {
        List<Map<String, Object>> observado = motorClient.construirObservado(fecha);
        return motorClient.simular(planActivoStore.getPlan(), observado);
    }
}
