package cl.gremtech.backend.recomendacion;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/recomendaciones")
public class RecomendacionController {

    private final RecomendacionService recomendacionService;

    public RecomendacionController(RecomendacionService recomendacionService) {
        this.recomendacionService = recomendacionService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> crearRecomendacion(
            @RequestBody(required = false) CrearRecomendacionRequest request
    ) {
        String origen = request != null ? request.origen() : null;
        String alertaId = request != null ? request.alertaId() : null;
        Map<String, Object> creada = recomendacionService.crearRecomendacion(origen, alertaId);
        return ResponseEntity.status(HttpStatus.CREATED).body(creada);
    }

    @GetMapping
    public List<Map<String, Object>> listarRecomendaciones() {
        return recomendacionService.listarRecomendaciones();
    }

    @GetMapping("/{id}")
    public Map<String, Object> obtenerRecomendacion(@PathVariable String id) {
        return recomendacionService.obtenerRecomendacion(id);
    }

    @PostMapping("/{id}/decision")
    public Map<String, Object> decidirRecomendacion(
            @PathVariable String id,
            @RequestBody DecisionRequest request
    ) {
        return recomendacionService.decidir(id, request);
    }
}
