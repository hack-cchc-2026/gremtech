package cl.gremtech.backend.alerta;

import cl.gremtech.backend.normativa.NormativaRagMotor;
import cl.gremtech.backend.normativa.NormativaService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plan de acción de cada alerta: qué hacer, quién y en qué plazo, con la normativa que lo respalda.
 *
 * <p>Los pasos son fijos por código (no los inventa un modelo) y la normativa sale del RAG del
 * motor ({@code POST /plan_accion}: medidas que los documentos exigen, con documento y página). Si
 * el RAG está apagado o no responde, se citan los artículos que encuentra la búsqueda por palabras
 * (DS 594 y Ley 16.744). La normativa de cada código se guarda 30 min: como las alertas ya no se
 * repiten, la consulta al motor se hace pocas veces y no frena el registro de eventos.
 */
@Service
public class PlanAccionService {

    private static final Logger log = LoggerFactory.getLogger(PlanAccionService.class);
    private static final Duration VIGENCIA = Duration.ofMinutes(30);
    private static final Duration VIGENCIA_SIN_EVIDENCIA = Duration.ofMinutes(5);

    record Plantilla(String responsable, String consulta, List<String> pasos) {
    }

    private record Normativa(List<Map<String, Object>> citas, String origen, Instant hasta) {
    }

    static final Map<String, Plantilla> PLANTILLAS = Map.ofEntries(
            Map.entry("EPP_FALTANTE", new Plantilla("supervisor",
                    "elementos de protección personal casco chaleco obligación del empleador",
                    List.of(
                            "Detener la tarea de la persona hasta que use {faltantes}.",
                            "Entregar el elemento faltante desde bodega y anotar la entrega.",
                            "Verificar en terreno que lo use bien puesto antes de retomar.",
                            "Si se repite en la jornada, hacer una charla de 5 minutos con la cuadrilla."))),
            Map.entry("SIN_CASCO", new Plantilla("supervisor",
                    "uso obligatorio de casco de seguridad elementos de protección personal",
                    List.of(
                            "Detener la tarea de la persona hasta que use casco.",
                            "Entregar un casco desde bodega y anotar la entrega.",
                            "Verificar en terreno que lo use con barbiquejo antes de retomar."))),
            Map.entry("SIN_CHALECO", new Plantilla("supervisor",
                    "ropa de alta visibilidad chaleco reflectante elementos de protección personal",
                    List.of(
                            "Pedir a la persona que se ponga el chaleco reflectante antes de seguir.",
                            "Entregar uno desde bodega si no lo tiene y anotar la entrega.",
                            "Revisar que el chaleco quede visible sobre la ropa."))),
            Map.entry("PERSONA_NO_IDENTIFICADA", new Plantilla("supervisor",
                    "control de acceso de personas ajenas a la faena",
                    List.of(
                            "Acercarse y pedir su identificación o su QR.",
                            "Si no es trabajador de la obra, acompañarlo fuera del área de faena.",
                            "Si es trabajador, registrar su QR antes de que siga trabajando.",
                            "Revisar el control de acceso del portón para que no se repita."))),
            Map.entry("SIN_CONSENTIMIENTO", new Plantilla("prevencionista",
                    "protección de datos personales del trabajador",
                    List.of(
                            "La cámara ya lo mantiene censurado: no hay riesgo de seguridad que atender.",
                            "Ofrecerle revisar o renovar su consentimiento, sin presionar.",
                            "Si lo revocó, respetar su decisión y no volver a pedirlo en la jornada."))),
            Map.entry("CERCA_DE_PELIGRO", new Plantilla("supervisor",
                    "distancia de seguridad maquinaria en movimiento carga suspendida señalización",
                    List.of(
                            "Alejar a la persona del peligro de inmediato.",
                            "Aislar el área con cinta o barrera y señalizarla.",
                            "Confirmar con el operador que tiene visibilidad o un señalero asignado.",
                            "Registrar el hecho como casi accidente."))),
            Map.entry("ZONA_RESTRINGIDA", new Plantilla("supervisor",
                    "zona de acceso restringido señalización de áreas peligrosas",
                    List.of(
                            "Retirar a la persona de la zona restringida.",
                            "Confirmar si su rol está autorizado; si no, reasignarle tarea.",
                            "Reforzar la señalización en el acceso a la zona."))),
            Map.entry("ZONA_SOBRE_CAPACIDAD", new Plantilla("supervisor",
                    "vías de circulación evacuación hacinamiento lugar de trabajo",
                    List.of(
                            "Mover cuadrillas a otra zona hasta quedar bajo el máximo.",
                            "Revisar la planificación de esta hora con el jefe de terreno.",
                            "Confirmar que las vías de evacuación siguen despejadas."))),
            Map.entry("MATERIAL_DESORDENADO", new Plantilla("supervisor",
                    "orden y aseo almacenamiento de materiales pasillos despejados",
                    List.of(
                            "Despejar los pasillos y vías de tránsito.",
                            "Apilar el material de forma estable y a baja altura.",
                            "Asignar un responsable del orden al cierre de cada tarea."))),
            Map.entry("RIESGO_ALTO_PROXIMA_HORA", new Plantilla("prevencionista",
                    "medidas preventivas planificación de tareas críticas",
                    List.of(
                            "Revisar la recomendación del agente para esta zona.",
                            "Reforzar la supervisión en la zona durante la próxima hora.",
                            "Reprogramar las tareas críticas si se puede."))),
            Map.entry("PELIGRO_EN_PASO", new Plantilla("supervisor",
                    "vías de tránsito despejadas señalización de peligros",
                    List.of(
                            "Abrir la escena y confirmar el peligro.",
                            "Despejar el paso o señalizar un desvío.",
                            "Si no hay peligro, marcarla como falso positivo.")))
    );

    private static final Plantilla GENERICA = new Plantilla("supervisor", null, List.of(
            "Revisar la situación en terreno.",
            "Anotar la medida tomada."));

    private final NormativaService normativaService;
    private final NormativaRagMotor ragMotor;
    private final boolean conNormativa;
    private final ConcurrentHashMap<String, Normativa> cache = new ConcurrentHashMap<>();

    public PlanAccionService(
            NormativaService normativaService,
            NormativaRagMotor ragMotor,
            @Value("${gremtech.alertas.plan-con-normativa:true}") boolean conNormativa
    ) {
        this.normativaService = normativaService;
        this.ragMotor = ragMotor;
        this.conNormativa = conNormativa;
    }

    /** Plan de la alerta. Nunca lanza: si algo falla, el plan va sin normativa. */
    public Map<String, Object> plan(String codigo, String severidad, List<String> faltantes) {
        Plantilla plantilla = codigo == null ? GENERICA : PLANTILLAS.getOrDefault(codigo, GENERICA);
        String faltantesTexto = faltantes == null || faltantes.isEmpty() ? "su EPP" : unirLista(faltantes);
        List<String> pasos = new ArrayList<>();
        for (String paso : plantilla.pasos()) {
            pasos.add(paso.replace("{faltantes}", faltantesTexto));
        }
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("pasos", pasos);
        plan.put("responsable", plantilla.responsable());
        plan.put("plazo", "alta".equals(severidad) ? "inmediato" : "durante el turno");
        Normativa normativa = normativa(plantilla.consulta());
        plan.put("normativa", normativa.citas());
        plan.put("origen_normativa", normativa.origen());
        return plan;
    }

    private Normativa normativa(String consulta) {
        if (!conNormativa || consulta == null) {
            return new Normativa(List.of(), "sin_evidencia", Instant.MAX);
        }
        Instant ahora = Instant.now();
        Normativa guardada = cache.get(consulta);
        if (guardada != null && ahora.isBefore(guardada.hasta())) {
            return guardada;
        }
        Normativa nueva;
        try {
            Optional<List<Map<String, Object>>> medidas = ragMotor.planAccion(consulta, 3);
            if (medidas.isPresent()) {
                nueva = new Normativa(medidas.get(), "rag", ahora.plus(VIGENCIA));
            } else {
                List<Map<String, Object>> citas = normativaService.buscar(consulta, 2).stream()
                        .map(NormativaService.Norma::cita)
                        .toList();
                nueva = citas.isEmpty()
                        ? new Normativa(List.of(), "sin_evidencia", ahora.plus(VIGENCIA_SIN_EVIDENCIA))
                        : new Normativa(citas, "palabras", ahora.plus(VIGENCIA));
            }
        } catch (RuntimeException e) {
            log.warn("Plan de acción sin normativa: {}", e.getMessage());
            nueva = new Normativa(List.of(), "sin_evidencia", ahora.plus(VIGENCIA_SIN_EVIDENCIA));
        }
        cache.put(consulta, nueva);
        return nueva;
    }

    static String unirLista(List<String> items) {
        if (items.size() == 1) {
            return items.get(0);
        }
        return String.join(", ", items.subList(0, items.size() - 1)) + " y " + items.get(items.size() - 1);
    }
}
