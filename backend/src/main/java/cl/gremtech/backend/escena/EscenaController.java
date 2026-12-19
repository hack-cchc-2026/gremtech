package cl.gremtech.backend.escena;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Escenas del peligro (contrato v1.3, sección 4b). */
@RestController
@RequestMapping("/api/escenas")
public class EscenaController {

    private final EscenaService escenaService;

    public EscenaController(EscenaService escenaService) {
        this.escenaService = escenaService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> crear(@RequestBody EscenaPeticion peticion) {
        return ResponseEntity.status(HttpStatus.CREATED).body(escenaService.crear(peticion));
    }

    @GetMapping
    public List<EscenaResumenResponse> listar(
            @RequestParam(required = false) String fecha,
            @RequestParam(required = false) String zona,
            @RequestParam(required = false) String estado
    ) {
        return escenaService.listar(fecha, zona, estado);
    }

    @GetMapping("/{id}")
    public EscenaResponse obtener(@PathVariable String id) {
        return escenaService.obtener(id);
    }

    @PatchMapping("/{id}")
    public EscenaResponse actualizarEstado(@PathVariable String id, @RequestBody EscenaEstadoPeticion peticion) {
        return escenaService.actualizarEstado(id, peticion);
    }

    @GetMapping("/{id}/impacto")
    public Map<String, Object> impacto(@PathVariable String id) {
        return escenaService.impacto(id);
    }
}
