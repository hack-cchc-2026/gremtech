package cl.gremtech.backend.evento;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/eventos")
public class EventoController {

    private final EventoService eventoService;

    public EventoController(EventoService eventoService) {
        this.eventoService = eventoService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> recibirEvento(@RequestBody EventoObservacionRequest request) {
        Map<String, Object> resultado = eventoService.procesarEvento(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(resultado);
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> listarEventos(
            @RequestParam(required = false) String zona,
            @RequestParam(required = false) String fecha,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return ResponseEntity.ok(eventoService.listarEventos(zona, fecha, limit));
    }

    @GetMapping("/area")
    public ResponseEntity<List<Map<String, Object>>> listarObservacionesArea(
            @RequestParam(required = false) String zona
    ) {
        return ResponseEntity.ok(eventoService.listarObservacionesArea(zona));
    }
}
