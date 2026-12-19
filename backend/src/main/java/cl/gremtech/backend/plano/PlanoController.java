package cl.gremtech.backend.plano;

import cl.gremtech.backend.common.ApiErrorResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Planos como entrada (contrato v1.4, sección 4c). */
@RestController
@RequestMapping("/api/planos")
public class PlanoController {

    private final PlanoService servicio;

    public PlanoController(PlanoService servicio) {
        this.servicio = servicio;
    }

    @PostMapping(consumes = "multipart/form-data")
    public Map<String, Object> leer(@RequestParam("archivo") MultipartFile archivo) throws IOException {
        return servicio.leer(archivo.getBytes(), archivo.getOriginalFilename());
    }

    @GetMapping
    public List<Map<String, Object>> listar() {
        return servicio.listar();
    }

    @GetMapping("/{id}")
    public Map<String, Object> obtener(@PathVariable String id) {
        return servicio.obtener(id);
    }

    @PostMapping("/{id}/confirmar")
    public Map<String, Object> confirmar(@PathVariable String id, @RequestBody PlanoConfirmarPeticion peticion) {
        return servicio.confirmar(id, peticion);
    }

    @ExceptionHandler(LectorPlano.LecturaPlanoException.class)
    public ResponseEntity<ApiErrorResponse> lecturaFallida(LectorPlano.LecturaPlanoException ex) {
        return ResponseEntity.status(ex.estado())
                .body(ApiErrorResponse.of(ex.codigo(), ex.getMessage(), List.of()));
    }
}
