package cl.gremtech.backend.agente;

import cl.gremtech.backend.coordinacion.MensajeAgenteService;
import cl.gremtech.backend.herramienta.HerramientasBackendService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.recomendacion.RecomendacionService;
import cl.gremtech.backend.restriccion.InstruccionEntity;
import cl.gremtech.backend.restriccion.InstruccionInspeccionRequest;
import cl.gremtech.backend.restriccion.InstruccionInspeccionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agente de área (versión por reglas, sin Claude todavía): mira lo que llega de la vista de arriba y decide
 * cuándo pedir una inspección al agente de terreno; cuando el terreno vuelve con hallazgos, deja un borrador
 * de recomendación para el prevencionista. Los mensajes salen marcados con `modelo: "plantilla"`.
 *
 * <p>Usa los servicios multiempresa: cada empresa tiene su propio enfriamiento y sus propios mensajes.
 * Un fallo del agente nunca debe rechazar el evento ni el acuse que lo disparó.
 */
@Service
public class AgenteAreaService {

    private static final Logger log = LoggerFactory.getLogger(AgenteAreaService.class);

    /** Criterio (sin fuente): no repetir la petición de inspección para la misma zona antes de este tiempo. */
    static final Duration ENFRIAMIENTO = Duration.ofMinutes(2);
    /** Criterio (sin fuente): desde cuántas personas en una zona se considera aglomeración. */
    static final int PERSONAS_AGLOMERACION = 5;
    private static final String ORIGEN = "agente_area";
    private static final String MODELO = "plantilla";
    /** Largo máximo del texto de un mensaje de agente (el backend rechaza más). */
    private static final int MAX_TEXTO_MENSAJE = 500;

    private final InstruccionInspeccionService inspeccionService;
    private final MensajeAgenteService mensajeService;
    private final RecomendacionService recomendacionService;
    private final HerramientasBackendService herramientas;

    private final Map<String, Instant> ultimaPeticion = new ConcurrentHashMap<>();
    private final Set<String> acusesProcesados = ConcurrentHashMap.newKeySet();

    public AgenteAreaService(
            InstruccionInspeccionService inspeccionService,
            MensajeAgenteService mensajeService,
            RecomendacionService recomendacionService,
            HerramientasBackendService herramientas
    ) {
        this.inspeccionService = inspeccionService;
        this.mensajeService = mensajeService;
        this.recomendacionService = recomendacionService;
        this.herramientas = herramientas;
    }

    /** Motivo por el que una zona pide inspección, o null si no hace falta. */
    static String motivo(String zona, int personas, Map<String, Integer> maquinaria, boolean detalleSuficiente) {
        boolean hayMaquinaria = maquinaria != null && maquinaria.values().stream().anyMatch(n -> n != null && n > 0);
        if (personas > 0 && !detalleSuficiente) {
            return personas + " personas en " + zona + "; desde arriba no se distingue el EPP";
        }
        if (personas >= PERSONAS_AGLOMERACION) {
            return "Aglomeración en " + zona + ": " + personas + " personas";
        }
        if (personas > 0 && hayMaquinaria) {
            return "Maquinaria cerca de personas en " + zona;
        }
        return null;
    }

    /** Evalúa una zona de la vista de arriba. Devuelve el id de la instrucción si pidió inspección. */
    public String evaluarZona(String zona, Integer personas, Map<String, Integer> maquinaria, boolean detalleSuficiente) {
        try {
            String motivo = motivo(zona, personas == null ? 0 : personas, maquinaria, detalleSuficiente);
            if (motivo == null || !reservarTurno(zona)) {
                return null;
            }
            Map<String, Object> instruccion = inspeccionService.crearInspeccion(new InstruccionInspeccionRequest(
                    zona, motivo, "alta", null, ORIGEN, MODELO));
            return instruccion.get("id") instanceof String id ? id : null;
        } catch (RuntimeException ex) {
            log.warn("El agente de área no pudo pedir inspección en {}: {}", zona, ex.getMessage());
            ultimaPeticion.remove(clave(zona));
            return null;
        }
    }

    /**
     * Cuando el terreno cumple una inspección con hallazgos, el agente de área deja un borrador de recomendación.
     * Una sola vez por instrucción.
     */
    public void procesarAcuse(InstruccionEntity instruccion, String estado, List<String> hallazgos) {
        if (instruccion == null || !"inspeccionar".equals(instruccion.getAccion())
                || !"cumplida".equals(estado) || hallazgos == null || hallazgos.isEmpty()) {
            return;
        }
        if (!acusesProcesados.add(empresa() + ":" + instruccion.getId())) {
            return;
        }
        try {
            String alertaId = hallazgos.getFirst();
            Map<String, Object> recomendacion = recomendacionService.crearRecomendacion(ORIGEN, alertaId);
            String recomendacionId = recomendacion.get("id") instanceof String s ? s : null;
            String texto = "Con el hallazgo de terreno dejé un borrador de recomendación para que el prevencionista lo revise.";
            String modelo = MODELO;
            try {
                // Paso 4 del ciclo: el reporte (Claude lo redacta si hay saldo; si no, plantilla).
                Map<String, Object> reporte = herramientas.redactarReporte(
                        instruccion.getZona(), alertaId, null, "Revisar el borrador de recomendación " + recomendacionId);
                if (reporte.get("resumen") instanceof String resumen && !resumen.isBlank()
                        && (texto + " " + resumen).length() <= MAX_TEXTO_MENSAJE) {
                    texto = texto + " " + resumen;
                    modelo = reporte.get("modelo") instanceof String m ? m : MODELO;
                }
            } catch (RuntimeException ex) {
                log.warn("El agente de área no pudo armar el reporte de {}: {}", instruccion.getId(), ex.getMessage());
            }
            mensajeService.publicar(
                    "area",
                    "persona",
                    "recomienda",
                    instruccion.getZona(),
                    texto,
                    instruccion.getId(),
                    alertaId,
                    recomendacionId,
                    modelo,
                    false
            );
        } catch (RuntimeException ex) {
            acusesProcesados.remove(empresa() + ":" + instruccion.getId());
            log.warn("El agente de área no pudo preparar la recomendación de {}: {}", instruccion.getId(), ex.getMessage());
        }
    }

    /** Para pruebas: borra el enfriamiento y los acuses ya procesados. */
    public void reiniciar() {
        ultimaPeticion.clear();
        acusesProcesados.clear();
    }

    private boolean reservarTurno(String zona) {
        Instant ahora = Instant.now();
        Instant limite = ahora.minus(ENFRIAMIENTO);
        boolean[] reservado = {false};
        ultimaPeticion.compute(clave(zona), (k, anterior) -> {
            if (anterior == null || anterior.isBefore(limite)) {
                reservado[0] = true;
                return ahora;
            }
            return anterior;
        });
        return reservado[0];
    }

    private String clave(String zona) {
        return empresa() + ":" + zona;
    }

    private static String empresa() {
        return TenantContext.getEmpresaIdOrDefault("default");
    }
}
