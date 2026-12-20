package cl.gremtech.backend.restriccion;

import cl.gremtech.backend.alerta.AlertaEntity;
import cl.gremtech.backend.alerta.AlertaRepository;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.coordinacion.MensajeAgenteService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.seguridad.DatoNoConfiable;
import cl.gremtech.backend.seguridad.SanitizadorTextoExterno;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class InstruccionInspeccionService {

    private static final String PREFIJO_ID = "I-";
    private static final int MAX_LARGO_ORIGEN = 64;
    private static final int MAX_LARGO_MODELO = 120;
    private static final int MAX_LARGO_MOTIVO_AGENTE = 180;

    private final InstruccionRepository instruccionRepository;
    private final PlanActivoStore planActivoStore;
    private final ObraWebSocketHandler webSocketHandler;
    private final MensajeAgenteService mensajeAgenteService;
    private final SanitizadorTextoExterno sanitizadorTextoExterno;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<String, Object> locksPorEmpresa = new ConcurrentHashMap<>();
    private final AlertaRepository alertaRepository;
    /**
     * Última alerta que existía al pedir cada inspección (empresa:instrucción → número de alerta).
     * Las alertas se numeran en orden por empresa; con la hora simulada su `ts` no sirve para ordenar.
     */
    private final ConcurrentHashMap<String, Long> marcaAlertas = new ConcurrentHashMap<>();
    static final int MAX_HALLAZGOS_DEDUCIDOS = 10;
    /** La inspección se pide porque desde arriba no se ve el EPP: esas alertas van primero. */
    private static final Set<String> CODIGOS_EPP = Set.of("EPP_FALTANTE", "SIN_CASCO", "SIN_CHALECO");

    public InstruccionInspeccionService(
            InstruccionRepository instruccionRepository,
            PlanActivoStore planActivoStore,
            ObraWebSocketHandler webSocketHandler,
            MensajeAgenteService mensajeAgenteService,
            SanitizadorTextoExterno sanitizadorTextoExterno,
            ObjectMapper objectMapper,
            AlertaRepository alertaRepository
    ) {
        this.alertaRepository = alertaRepository;
        this.instruccionRepository = instruccionRepository;
        this.planActivoStore = planActivoStore;
        this.webSocketHandler = webSocketHandler;
        this.mensajeAgenteService = mensajeAgenteService;
        this.sanitizadorTextoExterno = sanitizadorTextoExterno;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public Map<String, Object> crearInspeccion(InstruccionInspeccionRequest req) {
        if (req == null) {
            throw new EventoValidacionException(
                    "Solicitud de inspeccion invalida",
                    List.of(new ValidationFieldError("body", null, "El cuerpo JSON es obligatorio"))
            );
        }

        Set<String> zonasValidas = planActivoStore.getZonasValidas();
        if (req.zona() == null || req.zona().isBlank()) {
            throw new EventoValidacionException(
                    "Zona invalida",
                    List.of(new ValidationFieldError("zona", req.zona(), "Zonas validas: " + zonasValidas))
            );
        }
        String zona = req.zona().trim();
        if (!zonasValidas.contains(zona)) {
            throw new EventoValidacionException(
                    "Zona no existe en el plan activo",
                    List.of(new ValidationFieldError("zona", zona, "Zonas validas: " + zonasValidas))
            );
        }

        if (req.motivo() == null || req.motivo().isBlank()) {
            throw new EventoValidacionException(
                    "Motivo de inspeccion obligatorio",
                    List.of(new ValidationFieldError("motivo", req.motivo(), "El campo 'motivo' es obligatorio"))
            );
        }
        int maxMotivo = sanitizadorTextoExterno.getMaxLargoMotivo();
        sanitizadorTextoExterno.validarLargoMaximo("motivo", req.motivo(), maxMotivo);
        String motivo = req.motivo().trim();

        String prioridad;
        if (req.prioridad() == null || req.prioridad().isBlank()) {
            prioridad = "alta";
        } else {
            prioridad = req.prioridad().trim().toLowerCase(Locale.ROOT);
            if (!ContratoConstantes.PRIORIDADES_INSPECCION.contains(prioridad)) {
                throw new EventoValidacionException(
                        "Prioridad de inspeccion invalida",
                        List.of(new ValidationFieldError(
                                "prioridad",
                                req.prioridad(),
                                "Valores permitidos: " + ContratoConstantes.PRIORIDADES_INSPECCION
                        ))
                );
            }
        }

        String mensajeVoz;
        if (req.mensajeVoz() != null && !req.mensajeVoz().isBlank()) {
            sanitizadorTextoExterno.validarLargoMaximo("mensaje_voz", req.mensajeVoz(), maxMotivo);
            mensajeVoz = req.mensajeVoz().trim();
        } else {
            mensajeVoz = "Inspección en " + etiquetaZonaVoz(zona) + ": revisar el equipo de protección.";
        }

        String origen;
        if (req.origen() != null && !req.origen().isBlank()) {
            sanitizadorTextoExterno.validarLargoMaximo("origen", req.origen(), MAX_LARGO_ORIGEN);
            origen = req.origen().trim();
        } else {
            origen = "agente_area";
        }

        String modeloEfectivo;
        if (req.modelo() != null && !req.modelo().isBlank()) {
            sanitizadorTextoExterno.validarLargoMaximo("modelo", req.modelo(), MAX_LARGO_MODELO);
            modeloEfectivo = req.modelo().trim();
        } else {
            modeloEfectivo = "plantilla";
        }

        List<String> destinatarios = List.of("portador");
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        String empresaKey = TenantContext.getEmpresaIdOrDefault("default");
        Object lock = locksPorEmpresa.computeIfAbsent(empresaKey, k -> new Object());

        InstruccionEntity saved;
        synchronized (lock) {
            String nextId = siguienteId();

            InstruccionEntity entity = new InstruccionEntity();
            entity.setId(nextId);
            entity.setRecomendacionId(null);
            entity.setAccion("inspeccionar");
            entity.setZona(zona);
            entity.setMotivo(motivo);
            entity.setPrioridad(prioridad);
            entity.setOrigen(origen);
            entity.setDestinatariosJson(toJson(destinatarios));
            entity.setMensajeVoz(mensajeVoz);
            entity.setEstado("enviada");
            entity.setEnviadaTs(ahora);

            saved = instruccionRepository.save(entity);
            marcaAlertas.put(empresaKey + ":" + saved.getId(), ultimoNumeroAlerta());
        }

        Map<String, Object> wsPayload = new LinkedHashMap<>();
        wsPayload.put("tipo", "instruccion");
        wsPayload.put("id", saved.getId());
        wsPayload.put("recomendacion_id", null);
        wsPayload.put("accion", "inspeccionar");
        wsPayload.put("zona", saved.getZona());
        wsPayload.put("motivo", saved.getMotivo());
        wsPayload.put("prioridad", saved.getPrioridad());
        wsPayload.put("origen", saved.getOrigen());
        wsPayload.put("destinatarios", destinatarios);
        wsPayload.put("mensaje_voz", saved.getMensajeVoz());
        wsPayload.put("estado", saved.getEstado());
        wsPayload.put("ts", ContratoConstantes.formatIso(saved.getEnviadaTs()));

        webSocketHandler.broadcast(wsPayload);

        int maxAgente = sanitizadorTextoExterno.getMaxLargoTextoAgente();
        DatoNoConfiable motivoSeguro = sanitizadorTextoExterno.encapsular(
                "motivo_inspeccion",
                saved.getMotivo(),
                Math.min(MAX_LARGO_MOTIVO_AGENTE, Math.max(1, maxAgente - 60))
        );
        String textoAgente = "Pido inspección en terreno en " + saved.getZona()
                + ": " + motivoSeguro.contenido() + ".";
        if (textoAgente.length() > maxAgente) {
            textoAgente = textoAgente.substring(0, maxAgente);
        }

        mensajeAgenteService.publicar(
                "area",
                "terreno",
                "pide_inspeccion",
                saved.getZona(),
                textoAgente,
                saved.getId(),
                null,
                null,
                modeloEfectivo,
                false
        );

        return wsPayload;
    }

    private String siguienteId() {
        int max = 0;
        for (InstruccionEntity inst : instruccionRepository.findAll()) {
            String id = inst.getId();
            if (id != null && id.startsWith(PREFIJO_ID)) {
                try {
                    int num = Integer.parseInt(id.substring(PREFIJO_ID.length()));
                    if (num > max) {
                        max = num;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignorar IDs no numericos
                }
            }
        }
        return String.format("%s%04d", PREFIJO_ID, max + 1);
    }

    private String etiquetaZonaVoz(String zonaId) {
        if (zonaId != null && zonaId.startsWith("Z-") && zonaId.length() > 2) {
            return "zona " + zonaId.substring(2);
        }
        return "zona " + zonaId;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "[]";
        }
    }

    /**
     * Hallazgos de una inspección cuando el terreno marca «cumplida» sin decir cuáles: las alertas de
     * esa zona creadas después de pedirla (no marcadas como falso positivo). Primero el EPP faltante (también sin casco o chaleco),
     * luego las de severidad alta. Si no se conoce la marca (el backend se reinició), solo la alerta
     * más reciente de la zona.
     */
    public List<String> hallazgosDesdeInstruccion(InstruccionEntity instruccion) {
        if (instruccion == null || !"inspeccionar".equals(instruccion.getAccion()) || instruccion.getZona() == null) {
            return List.of();
        }
        String empresaKey = TenantContext.getEmpresaIdOrDefault("default");
        Long marca = marcaAlertas.get(empresaKey + ":" + instruccion.getId());
        List<AlertaEntity> candidatas = alertaRepository.findTop50ByZonaOrderByTsDesc(instruccion.getZona()).stream()
                .filter(a -> !a.isFalsoPositivo())
                .filter(a -> numeroAlerta(a.getId()) > 0)
                .toList();
        if (marca == null) {
            return candidatas.stream()
                    .max(Comparator.comparingLong(a -> numeroAlerta(a.getId())))
                    .map(a -> List.of(a.getId()))
                    .orElse(List.of());
        }
        return candidatas.stream()
                .filter(a -> numeroAlerta(a.getId()) > marca)
                .sorted(Comparator.comparingInt(InstruccionInspeccionService::prioridadHallazgo)
                        .thenComparingLong(a -> numeroAlerta(a.getId())))
                .limit(MAX_HALLAZGOS_DEDUCIDOS)
                .map(AlertaEntity::getId)
                .toList();
    }

    private long ultimoNumeroAlerta() {
        return alertaRepository.findAllIds().stream()
                .mapToLong(InstruccionInspeccionService::numeroAlerta)
                .max()
                .orElse(0L);
    }

    private static int prioridadHallazgo(AlertaEntity alerta) {
        if (CODIGOS_EPP.contains(alerta.getCodigo())) {
            return 0;
        }
        return "alta".equals(alerta.getSeveridad()) ? 1 : 2;
    }

    static long numeroAlerta(String id) {
        if (id == null || !id.startsWith("A-")) {
            return -1L;
        }
        try {
            return Long.parseLong(id.substring(2));
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }
}
