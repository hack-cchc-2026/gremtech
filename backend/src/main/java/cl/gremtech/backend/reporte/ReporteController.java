package cl.gremtech.backend.reporte;

import cl.gremtech.backend.alerta.AlertaAtencionService;
import cl.gremtech.backend.alerta.AlertaRepository;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.evento.ObservacionEntity;
import cl.gremtech.backend.evento.ObservacionRepository;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.recomendacion.RecomendacionEntity;
import cl.gremtech.backend.recomendacion.RecomendacionRepository;
import cl.gremtech.backend.restriccion.RestriccionRepository;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api")
public class ReporteController {

    private static final long UMBRAL_SIN_OBSERVACION_HORAS = 3L;

    private final PlanActivoStore planActivoStore;
    private final ObservacionRepository observacionRepository;
    private final AlertaRepository alertaRepository;
    private final AlertaAtencionService alertaAtencionService;
    private final RecomendacionRepository recomendacionRepository;
    private final RestriccionRepository restriccionRepository;
    private final TrabajadorRepository trabajadorRepository;

    public ReporteController(
            PlanActivoStore planActivoStore,
            ObservacionRepository observacionRepository,
            AlertaRepository alertaRepository,
            AlertaAtencionService alertaAtencionService,
            RecomendacionRepository recomendacionRepository,
            RestriccionRepository restriccionRepository,
            TrabajadorRepository trabajadorRepository
    ) {
        this.planActivoStore = planActivoStore;
        this.observacionRepository = observacionRepository;
        this.alertaRepository = alertaRepository;
        this.alertaAtencionService = alertaAtencionService;
        this.recomendacionRepository = recomendacionRepository;
        this.restriccionRepository = restriccionRepository;
        this.trabajadorRepository = trabajadorRepository;
    }

    @GetMapping("/recordatorios")
    public Map<String, Object> obtenerRecordatorios() {
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        List<Map<String, Object>> pendientes = new ArrayList<>();
        List<Map<String, Object>> zonasEstado = new ArrayList<>();

        for (String zona : planActivoStore.getZonasValidas()) {
            Optional<ObservacionEntity> ultimaOpt = observacionRepository.findFirstByZonaOrderByTsDesc(zona);
            boolean requiereObservacion;
            String ultimaTs = null;
            Long horasSinObs = null;
            String mensaje;

            if (ultimaOpt.isEmpty() || ultimaOpt.get().getTs() == null) {
                requiereObservacion = true;
                mensaje = "Zona " + zona + " sin observaciones registradas en la jornada.";
            } else {
                OffsetDateTime ts = ultimaOpt.get().getTs();
                ultimaTs = ContratoConstantes.formatIso(ts);
                long horas = Math.max(0L, Duration.between(ts, ahora).toHours());
                horasSinObs = horas;
                requiereObservacion = ts.isBefore(ahora.minusHours(UMBRAL_SIN_OBSERVACION_HORAS));
                mensaje = requiereObservacion
                        ? "Zona " + zona + " lleva mas de " + UMBRAL_SIN_OBSERVACION_HORAS + " horas sin observacion."
                        : "Zona " + zona + " con observacion reciente.";
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("zona", zona);
            item.put("requiere_observacion", requiereObservacion);
            item.put("ultima_observacion", ultimaTs);
            item.put("horas_sin_observacion", horasSinObs);
            item.put("mensaje", mensaje);

            zonasEstado.add(item);
            if (requiereObservacion) {
                pendientes.add(item);
            }
        }

        Map<String, Object> bandejaAlertas = alertaAtencionService.obtenerBandejaPendientes(null, null, null, ahora);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ts", ContratoConstantes.formatIso(ahora));
        response.put("umbral_horas", UMBRAL_SIN_OBSERVACION_HORAS);
        response.put("pendientes", pendientes);
        response.put("zonas", zonasEstado);
        response.put("alertas_sin_atender", bandejaAlertas.get("alertas"));
        response.put("resumen_alertas_pendientes", Map.of(
                "total", bandejaAlertas.get("total"),
                "pendientes_acuse", bandejaAlertas.get("pendientes_acuse"),
                "en_atencion", bandejaAlertas.get("en_atencion"),
                "bloqueantes", bandejaAlertas.get("bloqueantes"),
                "escaladas", bandejaAlertas.get("escaladas"),
                "zonas_con_bloqueo", bandejaAlertas.get("zonas_con_bloqueo")
        ));
        return response;
    }

    @GetMapping("/reportes/diario")
    public Map<String, Object> obtenerReporteDiario() {
        List<RecomendacionEntity> recomendaciones = recomendacionRepository.findAll();
        long aprobadas = recomendaciones.stream()
                .filter(r -> "aprobada".equalsIgnoreCase(r.getEstado()))
                .count();
        long rechazadas = recomendaciones.stream()
                .filter(r -> "rechazada".equalsIgnoreCase(r.getEstado()))
                .count();

        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        long totalTrabajadores = trabajadorRepository.count();
        long consentimientosExpirados = trabajadorRepository.countByConsentimientoTrueAndValidoHastaBefore(hoy);
        long totalConsentimientoTrue = trabajadorRepository.countByConsentimientoTrue();
        long consentimientosVigentes = Math.max(0L, totalConsentimientoTrue - consentimientosExpirados);
        long consentimientosRevocados = trabajadorRepository.countByConsentimientoFalseAndRevocadoEnIsNotNull();
        long trabajadoresPendientes = Math.max(0L, totalTrabajadores - consentimientosVigentes - consentimientosRevocados);

        Map<String, Object> metricasAlertas = alertaAtencionService.obtenerMetricasAtencion(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ts", ContratoConstantes.nowIso());
        response.put("total_observaciones", observacionRepository.count());
        response.put("total_alertas", alertaRepository.count());
        response.put("falsos_positivos", alertaRepository.countByFalsoPositivoTrue());
        response.put("alertas_pendientes", metricasAlertas.get("pendientes"));
        response.put("alertas_en_atencion", metricasAlertas.get("en_atencion"));
        response.put("alertas_atendidas", metricasAlertas.get("atendidas"));
        response.put("alertas_escaladas", metricasAlertas.get("escaladas"));
        response.put("recordatorios_alertas_emitidos", metricasAlertas.get("recordatorios_emitidos"));
        response.put("tasa_atencion_alertas_pct", metricasAlertas.get("tasa_atencion_pct"));
        response.put("tiempo_promedio_acuse_seg", metricasAlertas.get("tiempo_promedio_acuse_seg"));
        response.put("recomendaciones_total", recomendaciones.size());
        response.put("recomendaciones_aprobadas", aprobadas);
        response.put("recomendaciones_rechazadas", rechazadas);
        response.put("restricciones_activas", restriccionRepository.findByActivaTrueOrderByIdAsc().size());
        response.put("trabajadores_registrados", totalTrabajadores);
        response.put("consentimientos_vigentes", consentimientosVigentes);
        response.put("consentimientos_expirados", consentimientosExpirados);
        response.put("consentimientos_revocados", consentimientosRevocados);
        response.put("trabajadores_pendientes", trabajadoresPendientes);
        return response;
    }
}
