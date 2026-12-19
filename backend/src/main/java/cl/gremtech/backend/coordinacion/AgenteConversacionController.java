package cl.gremtech.backend.coordinacion;

import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.seguridad.AuditoriaHerramientaService;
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
@RequestMapping("/api/agentes")
public class AgenteConversacionController {

    private final MensajeAgenteService mensajeAgenteService;
    private final AuditoriaHerramientaService auditoriaHerramientaService;

    public AgenteConversacionController(
            MensajeAgenteService mensajeAgenteService,
            AuditoriaHerramientaService auditoriaHerramientaService
    ) {
        this.mensajeAgenteService = mensajeAgenteService;
        this.auditoriaHerramientaService = auditoriaHerramientaService;
    }

    @GetMapping("/conversacion")
    public List<Map<String, Object>> listarConversacion(
            @RequestParam(required = false) String fecha,
            @RequestParam(required = false) String zona,
            @RequestParam(required = false) Integer limit
    ) {
        return mensajeAgenteService.listarConversacion(fecha, zona, limit);
    }

    @PostMapping("/conversacion")
    public ResponseEntity<Map<String, Object>> publicarMensaje(
            @RequestBody MensajeAgenteRequest request
    ) {
        if (request == null) {
            throw new EventoValidacionException(
                    "Solicitud de mensaje invalida",
                    List.of(new ValidationFieldError("body", null, "El cuerpo JSON es obligatorio"))
            );
        }
        Map<String, String> refs = request.refs();
        String instruccionId = refs != null ? refs.get("instruccion_id") : null;
        String alertaId = refs != null ? refs.get("alerta_id") : null;
        String recomendacionId = refs != null ? refs.get("recomendacion_id") : null;
        boolean esEjemplo = Boolean.TRUE.equals(request.esEjemplo());

        Map<String, Object> creado = mensajeAgenteService.publicar(
                request.de(),
                request.para(),
                request.accion(),
                request.zona(),
                request.texto(),
                instruccionId,
                alertaId,
                recomendacionId,
                request.modelo(),
                esEjemplo
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(creado);
    }

    @GetMapping("/auditoria")
    public List<Map<String, Object>> listarAuditoria(
            @RequestParam(required = false, defaultValue = "50") int limit
    ) {
        return auditoriaHerramientaService.listarRecientes(limit);
    }
}
