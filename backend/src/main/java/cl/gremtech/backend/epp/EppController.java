package cl.gremtech.backend.epp;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/epp")
public class EppController {

    private final EppPorRolService eppPorRolService;

    public EppController(EppPorRolService eppPorRolService) {
        this.eppPorRolService = eppPorRolService;
    }

    @GetMapping("/por-rol")
    public ResponseEntity<Map<String, Object>> obtenerPorRol() {
        return ResponseEntity.ok(eppPorRolService.obtenerConfiguracion());
    }
}
