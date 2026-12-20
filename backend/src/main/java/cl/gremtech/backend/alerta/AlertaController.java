package cl.gremtech.backend.alerta;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/alertas")
public class AlertaController {

    private final AlertaDispatchService alertaDispatchService;
    private final AlertaAtencionService alertaAtencionService;

    public AlertaController(
            AlertaDispatchService alertaDispatchService,
            AlertaAtencionService alertaAtencionService
    ) {
        this.alertaDispatchService = alertaDispatchService;
        this.alertaAtencionService = alertaAtencionService;
    }

    @GetMapping
    public ResponseEntity<List<AlertaResponse>> listarAlertas(
            @RequestParam(required = false) String zona,
            @RequestParam(name = "estado_atencion", required = false) String estadoAtencion,
            @RequestParam(required = false) String rol,
            @RequestParam(name = "solo_pendientes", required = false) Boolean soloPendientes
    ) {
        return ResponseEntity.ok(alertaAtencionService.listarAlertas(zona, estadoAtencion, rol, soloPendientes));
    }

    @GetMapping("/pendientes")
    public ResponseEntity<Map<String, Object>> listarPendientes(
            @RequestParam(required = false) String rol,
            @RequestParam(required = false) String zona,
            @RequestParam(required = false) String trabajador
    ) {
        return ResponseEntity.ok(alertaAtencionService.obtenerBandejaPendientes(rol, zona, trabajador, null));
    }

    @GetMapping("/metricas-atencion")
    public ResponseEntity<Map<String, Object>> metricasAtencion() {
        return ResponseEntity.ok(alertaAtencionService.obtenerMetricasAtencion(null));
    }

    @PostMapping("/verificar-atencion")
    public ResponseEntity<Map<String, Object>> verificarAtencion() {
        return ResponseEntity.ok(alertaAtencionService.verificarAlertasDesatendidas(OffsetDateTime.now(
                cl.gremtech.backend.common.ContratoConstantes.ZONA_CHILE
        )));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AlertaResponse> obtenerAlerta(@PathVariable String id) {
        return ResponseEntity.ok(alertaAtencionService.obtenerPorId(id));
    }

    @GetMapping("/{id}/historial")
    public ResponseEntity<List<AlertaAtencionHistorialResponse>> obtenerHistorial(@PathVariable String id) {
        return ResponseEntity.ok(alertaAtencionService.obtenerHistorial(id));
    }

    @PostMapping("/{id}/acuse")
    public ResponseEntity<AlertaResponse> acusarAlerta(
            @PathVariable String id,
            @RequestBody(required = false) AlertaAcuseRequest request
    ) {
        return ResponseEntity.ok(alertaAtencionService.acusarAlerta(id, request));
    }

    @PostMapping("/{id}/atender")
    public ResponseEntity<AlertaResponse> atenderAlerta(
            @PathVariable String id,
            @RequestBody(required = false) AlertaAtenderRequest request
    ) {
        return ResponseEntity.ok(alertaAtencionService.atenderAlerta(id, request));
    }

    @PostMapping("/{id}/evaluar")
    public ResponseEntity<AlertaResponse> evaluarAlerta(
            @PathVariable String id,
            @RequestBody(required = false) AlertaEvaluarRequest request
    ) {
        return ResponseEntity.ok(alertaAtencionService.evaluarAlerta(id, request));
    }

    @PostMapping("/{id}/falso-positivo")
    public ResponseEntity<AlertaResponse> marcarFalsoPositivo(
            @PathVariable String id,
            @RequestBody(required = false) FalsoPositivoRequest request
    ) {
        AlertaEntity saved = alertaDispatchService.marcarFalsoPositivo(
                id,
                request != null ? request.motivo() : null,
                request != null ? request.usuario() : null,
                request != null ? request.rol() : null
        );
        return ResponseEntity.ok(alertaAtencionService.toResponse(saved));
    }
}
