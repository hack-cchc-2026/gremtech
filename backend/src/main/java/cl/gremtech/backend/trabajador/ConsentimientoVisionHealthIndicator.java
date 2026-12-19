package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Map;

@Component("consentimientoVision")
public class ConsentimientoVisionHealthIndicator implements HealthIndicator {

    private final ConsentimientoVisionSyncService visionSyncService;
    private final TrabajadorRepository trabajadorRepository;

    public ConsentimientoVisionHealthIndicator(
            ConsentimientoVisionSyncService visionSyncService,
            TrabajadorRepository trabajadorRepository,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this.visionSyncService = visionSyncService;
        this.trabajadorRepository = trabajadorRepository;

        MeterRegistry registry = meterRegistryProvider == null ? null : meterRegistryProvider.getIfAvailable();
        if (registry != null) {
            Gauge.builder("gremtech.trabajadores.registrados", trabajadorRepository, TrabajadorRepository::count)
                    .description("Total de trabajadores registrados en la obra")
                    .register(registry);
            Gauge.builder("gremtech.consentimientos.vigentes", this, ConsentimientoVisionHealthIndicator::contarVigentesEfectivos)
                    .description("Trabajadores con consentimiento vigente y no expirado")
                    .register(registry);
            Gauge.builder("gremtech.vision.camaras.activas", visionSyncService, ConsentimientoVisionSyncService::getCamarasActivas)
                    .description("Camaras de vision con actividad reciente dentro del timeout")
                    .register(registry);
        }
    }

    @Override
    public Health health() {
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        long registrados = trabajadorRepository.count();
        long consentimientosTrue = trabajadorRepository.countByConsentimientoTrue();
        long expirados = trabajadorRepository.countByConsentimientoTrueAndValidoHastaBefore(hoy);
        long vigentes = Math.max(0L, consentimientosTrue - expirados);
        long revocados = trabajadorRepository.countByConsentimientoFalseAndRevocadoEnIsNotNull();

        Map<String, Object> estado = visionSyncService.obtenerEstadoVision(
                registrados,
                vigentes,
                revocados,
                expirados
        );

        return Health.up()
                .withDetail("vision_activa", estado.get("vision_activa"))
                .withDetail("sincronizado", estado.get("sincronizado"))
                .withDetail("camaras_activas", estado.get("camaras_activas"))
                .withDetail("version_actual", estado.get("version_actual"))
                .withDetail("trabajadores_registrados", registrados)
                .withDetail("consentimientos_vigentes", vigentes)
                .withDetail("consentimientos_revocados", revocados)
                .withDetail("consentimientos_expirados", expirados)
                .withDetail("total_consultas_qr", estado.get("total_consultas_qr"))
                .build();
    }

    private double contarVigentesEfectivos() {
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        long consentimientosTrue = trabajadorRepository.countByConsentimientoTrue();
        long expirados = trabajadorRepository.countByConsentimientoTrueAndValidoHastaBefore(hoy);
        return Math.max(0L, consentimientosTrue - expirados);
    }
}
