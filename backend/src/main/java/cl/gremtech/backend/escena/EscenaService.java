package cl.gremtech.backend.escena;

import cl.gremtech.backend.alerta.AlertaDispatchService;
import cl.gremtech.backend.alerta.AlertaRepository;
import cl.gremtech.backend.common.ConflictoRecursoException;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.MotorNoDisponibleException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.riesgo.MotorClient;
import cl.gremtech.backend.seguridad.SanitizadorTextoExterno;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class EscenaService {

    private static final Logger log = LoggerFactory.getLogger(EscenaService.class);
    private static final Pattern ESCENA_ID_PATTERN = Pattern.compile("^E-(\\d+)$");

    public static final Set<String> ESTADOS = Set.of("abierta", "despejada", "falso_positivo");

    /** Hora de colación: el motor da riesgo cero (motor/app/factores.py, COLACION). */
    private static final int COLACION = 13;

    /**
     * Qué factor del motor activa cada objeto (motor/app/factores.py, PELIGRO_A_FACTOR). Los multiplicadores
     * no se copian aquí: salen de GET /fuentes del motor.
     */
    private static final Map<String, String> FACTOR_POR_PELIGRO = Map.of(
            "silla", "maquina_carga",
            "escalera", "altura"
    );

    private final EscenaRepository escenaRepository;
    private final AlertaRepository alertaRepository;
    private final AlertaDispatchService alertaDispatchService;
    private final EscenaValidator escenaValidator;
    private final MotorClient motorClient;
    private final PlanActivoStore planActivoStore;
    private final EmpresaRegistryService empresaRegistryService;
    private final SanitizadorTextoExterno sanitizadorTextoExterno;
    private final ObjectMapper objectMapper;
    private final long retencionHoras;

    private final ConcurrentHashMap<String, AtomicLong> secuenciaPorEmpresa = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> idLockPorEmpresa = new ConcurrentHashMap<>();

    public EscenaService(
            EscenaRepository escenaRepository,
            AlertaRepository alertaRepository,
            AlertaDispatchService alertaDispatchService,
            EscenaValidator escenaValidator,
            MotorClient motorClient,
            PlanActivoStore planActivoStore,
            EmpresaRegistryService empresaRegistryService,
            SanitizadorTextoExterno sanitizadorTextoExterno,
            ObjectMapper objectMapper,
            // Criterio: 24 h (a validar con la obra y el prevencionista), no viene de una norma.
            @Value("${gremtech.escenas.retencion-horas:24}") long retencionHoras
    ) {
        this.escenaRepository = escenaRepository;
        this.alertaRepository = alertaRepository;
        this.alertaDispatchService = alertaDispatchService;
        this.escenaValidator = escenaValidator;
        this.motorClient = motorClient;
        this.planActivoStore = planActivoStore;
        this.empresaRegistryService = empresaRegistryService;
        this.sanitizadorTextoExterno = sanitizadorTextoExterno;
        this.objectMapper = objectMapper;
        this.retencionHoras = retencionHoras;
    }

    @PostConstruct
    void initSecuencia() {
        for (TenantInfo tenant : empresaRegistryService.listarEmpresas()) {
            TenantContext.runWithTenant(tenant, () -> initSecuenciaEmpresa(tenant.empresaId()));
        }
    }

    private void initSecuenciaEmpresa(String empresaId) {
        long max = 0;
        List<String> ids = new ArrayList<>(escenaRepository.findTodosLosIds());
        ids.addAll(alertaRepository.findEscenaIdsUsados());
        for (String id : ids) {
            if (id == null) {
                continue;
            }
            Matcher m = ESCENA_ID_PATTERN.matcher(id.trim());
            if (m.matches()) {
                try {
                    max = Math.max(max, Long.parseLong(m.group(1)));
                } catch (NumberFormatException ignored) {
                    // id con sufijo fuera de rango: se ignora
                }
            }
        }
        secuenciaPorEmpresa.put(empresaId, new AtomicLong(max));
    }

    /** Guarda la escena y emite `PELIGRO_EN_PASO` con `escena_id`. La escena queda guardada antes del aviso por WS. */
    public Map<String, Object> crear(EscenaPeticion req) {
        String empresaId = empresaRegistryService.obtenerTenantActual().empresaId();
        if (req != null) {
            empresaRegistryService.validarORegistrarCamara(req.camara(), empresaId);
        }
        EscenaValidada v = escenaValidator.validar(req);

        EscenaEntity e = new EscenaEntity();
        e.setTs(v.ts());
        e.setFecha(v.fecha());
        e.setZona(req.zona().trim());
        e.setHora(v.hora());
        e.setCamara(req.camara());
        e.setFuente(v.fuente());
        e.setAncho(req.ancho());
        e.setAlto(req.alto());
        e.setFondoJpg(req.fondoJpg());
        e.setProfundidadPng(req.profundidadPng());
        e.setProfundidadAncho(req.profundidadAncho());
        e.setProfundidadAlto(req.profundidadAlto());
        e.setModeloProfundidad(req.modeloProfundidad());
        e.setPeligrosJson(toJson(v.peligros()));
        e.setEstado("abierta");
        e.setEsEjemplo(Boolean.TRUE.equals(req.esEjemplo()));

        Object idLock = idLockPorEmpresa.computeIfAbsent(empresaId, k -> new Object());
        EscenaEntity guardada;
        synchronized (idLock) {
            e.setId(siguienteId(empresaId));
            guardada = escenaRepository.save(e);
        }

        String mensaje = mensajeAlerta(v.peligros(), guardada.getZona());
        Optional<Map<String, Object>> alerta = alertaDispatchService.emitirAlertaDeEscena(
                guardada.getZona(), guardada.getId(), mensaje, v.ts());
        if (alerta.isPresent()) {
            guardada.setAlertaId((String) alerta.get().get("id"));
            guardada = escenaRepository.save(guardada);
        }

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("ok", true);
        respuesta.put("id", guardada.getId());
        respuesta.put("zona", guardada.getZona());
        respuesta.put("hora", guardada.getHora());
        if (v.horaSimulada()) {
            respuesta.put("hora_simulada", true);
        }
        // null si la alerta quedó en cooldown (misma zona y código en menos de 30 s)
        respuesta.put("alerta_id", guardada.getAlertaId());
        return respuesta;
    }

    public List<EscenaResumenResponse> listar(String fecha, String zona, String estado) {
        List<ValidationFieldError> errores = new ArrayList<>();
        LocalDate fechaFiltro = null;
        if (fecha != null && !fecha.isBlank()) {
            try {
                fechaFiltro = LocalDate.parse(fecha.trim());
            } catch (DateTimeParseException ex) {
                errores.add(new ValidationFieldError("fecha", fecha, "La fecha debe ser AAAA-MM-DD"));
            }
        }
        if (estado != null && !estado.isBlank() && !ESTADOS.contains(estado.trim())) {
            errores.add(new ValidationFieldError("estado", estado, "El estado debe ser abierta, despejada o falso_positivo"));
        }
        if (!errores.isEmpty()) {
            throw new EventoValidacionException(errores);
        }

        List<EscenaResumen> filas = fechaFiltro != null
                ? escenaRepository.findByFechaOrderByTsDesc(fechaFiltro)
                : escenaRepository.findAllByOrderByTsDesc();
        String zonaFiltro = zona == null || zona.isBlank() ? null : zona.trim();
        String estadoFiltro = estado == null || estado.isBlank() ? null : estado.trim();

        return filas.stream()
                .filter(f -> zonaFiltro == null || zonaFiltro.equals(f.getZona()))
                .filter(f -> estadoFiltro == null || estadoFiltro.equals(f.getEstado()))
                .map(f -> new EscenaResumenResponse(
                        f.getId(),
                        ContratoConstantes.formatIso(f.getTs()),
                        f.getZona(),
                        f.getHora(),
                        parsePeligros(f.getPeligrosJson()),
                        f.getEstado(),
                        f.getAlertaId(),
                        f.isEsEjemplo()))
                .toList();
    }

    public EscenaResponse obtener(String id) {
        return aRespuesta(buscar(id));
    }

    /** Cambia el estado. `falso_positivo` también marca la alerta (mismo código que /api/alertas/{id}/falso-positivo). */
    public EscenaResponse actualizarEstado(String id, EscenaEstadoPeticion req) {
        if (req == null || req.estado() == null || !ESTADOS.contains(req.estado().trim())) {
            throw new EventoValidacionException(List.of(new ValidationFieldError(
                    "estado", req == null ? null : req.estado(),
                    "El estado debe ser abierta, despejada o falso_positivo")));
        }
        sanitizadorTextoExterno.validarLargoMaximo(
                "motivo",
                req.motivo(),
                sanitizadorTextoExterno.getMaxLargoMotivo()
        );
        EscenaEntity e = buscar(id);
        String estado = req.estado().trim();
        String motivo = req.motivo() != null && !req.motivo().isBlank() ? req.motivo().trim() : null;
        if ("falso_positivo".equals(estado) && motivo == null) {
            throw new EventoValidacionException(List.of(new ValidationFieldError(
                    "motivo", req.motivo(), "Un falso positivo necesita un motivo")));
        }
        e.setEstado(estado);
        e.setMotivo(motivo);
        EscenaEntity guardada = escenaRepository.save(e);
        if ("falso_positivo".equals(estado) && guardada.getAlertaId() != null
                && alertaRepository.existsById(guardada.getAlertaId())) {
            alertaDispatchService.marcarFalsoPositivo(guardada.getAlertaId(), motivo);
        }
        return aRespuesta(guardada);
    }

    /**
     * Riesgo de la celda (zona, hora) de la escena con el peligro y sin él, calculado por el motor con la misma
     * semilla y el mismo plan. Si el motor no responde, error: no se usa el ejemplo.
     */
    public Map<String, Object> impacto(String id) {
        EscenaEntity e = buscar(id);
        int hora = e.getHora() == null ? -1 : e.getHora();
        if (hora < 8 || hora > 17) {
            throw new ConflictoRecursoException("La escena es de las " + hora
                    + ":00, fuera de la jornada (08:00 a 17:59): el motor no tiene celda para esa hora");
        }
        List<String> codigos = new ArrayList<>(new LinkedHashSet<>(
                parsePeligros(e.getPeligrosJson()).stream().map(PeligroEscena::codigo).toList()));
        String fecha = e.getFecha() != null ? e.getFecha().toString() : null;

        List<Map<String, Object>> observado = motorClient.construirObservado(fecha);
        Map<String, Object> filaBase = null;
        List<Map<String, Object>> otras = new ArrayList<>();
        for (Map<String, Object> fila : observado) {
            if (e.getZona().equals(fila.get("zona")) && Integer.valueOf(hora).equals(fila.get("hora"))) {
                filaBase = fila;
            } else {
                otras.add(fila);
            }
        }
        if (filaBase == null) {
            // Sin observación en esa celda: solo cuentan los peligros de la escena; el motor pone las personas del plan.
            filaBase = new LinkedHashMap<>();
            filaBase.put("zona", e.getZona());
            filaBase.put("hora", hora);
            filaBase.put("ts", ContratoConstantes.formatIso(e.getTs()));
            filaBase.put("personas", 0);
            filaBase.put("no_identificadas", 0);
            filaBase.put("sin_casco", 0);
            filaBase.put("sin_chaleco", 0);
            filaBase.put("cerca_de_peligro", 0);
            filaBase.put("peligros", List.of());
        }
        @SuppressWarnings("unchecked")
        List<String> peligrosBase = filaBase.get("peligros") instanceof List<?> l ? (List<String>) l : List.of();
        Set<String> conPeligros = new LinkedHashSet<>(peligrosBase);
        conPeligros.addAll(codigos);
        Set<String> sinPeligros = new LinkedHashSet<>(peligrosBase);
        sinPeligros.removeAll(codigos);

        Map<String, Object> plan = planActivoStore.getPlan();
        Map<String, Object> simCon = motorClient.simularEstricto(plan, conObservado(otras, filaBase, conPeligros), fecha);
        Map<String, Object> simSin = motorClient.simularEstricto(plan, conObservado(otras, filaBase, sinPeligros), fecha);

        Map<String, Object> celdaCon = celda(simCon, e.getZona(), hora);
        Map<String, Object> celdaSin = celda(simSin, e.getZona(), hora);

        // Reducción relativa de quitar el peligro, sobre el índice de la celda (la cifra que ve el supervisor; la
        // `prob` del motor viene redondeada a 6 decimales). Se defiende el orden y la diferencia, no la absoluta.
        String medida = celdaCon.containsKey("indice") && celdaSin.containsKey("indice") ? "indice" : "prob";
        double conValor = numero(celdaCon.get(medida));
        double sinValor = numero(celdaSin.get(medida));
        double reduccion = conValor > 0 ? Math.round((conValor - sinValor) / conValor * 1000.0) / 10.0 : 0.0;
        List<Map<String, Object>> factores = factoresCriterio(codigos);

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("escena_id", e.getId());
        r.put("zona", e.getZona());
        r.put("hora", hora);
        r.put("peligros", codigos);
        r.put("con", resumenCelda(celdaCon));
        r.put("sin", resumenCelda(celdaSin));
        r.put("reduccion_pct", reduccion);
        // Si quitar el peligro no cambia nada, se dice por qué (lo que se puede saber con lo que respondió el motor)
        String sinEfecto = null;
        if (conValor == sinValor) {
            sinEfecto = hora == COLACION ? "colacion"
                    : numero(celdaCon.get("personas")) == 0 ? "sin_personas" : "factor_ya_en_plan";
        }
        r.put("sin_efecto", sinEfecto);
        r.put("lectura", lectura(sinEfecto, reduccion, codigos, factores));
        r.put("factores_criterio", factores);
        r.put("n_sim", simCon.get("n_sim"));
        r.put("semilla", simCon.get("semilla"));
        r.put("nota", "Riesgo relativo de la celda según el motor, con los mismos parámetros y la misma semilla; "
                + "no es la probabilidad absoluta de un accidente. La reconstrucción 3D es ilustrativa.");
        return r;
    }

    /** Frase para la pantalla, armada solo con lo que respondió el motor (no agrega cifras propias). */
    private String lectura(String sinEfecto, double reduccion, List<String> codigos, List<Map<String, Object>> factores) {
        String que = String.join(" y ", codigos);
        if (sinEfecto == null) {
            return "Sin " + que + ", el riesgo relativo de la celda baja "
                    + String.format(java.util.Locale.forLanguageTag("es-CL"), "%.1f", reduccion) + " % según el motor.";
        }
        String factor = factores.stream().map(f -> String.valueOf(f.get("factor"))).distinct()
                .reduce((a, b) -> a + " y " + b).orElse("");
        return switch (sinEfecto) {
            case "colacion" -> "A la hora de colación el motor da riesgo cero: la " + que + " no cambia la cifra.";
            case "sin_personas" -> "No hay personas en esta celda (ni planificadas ni vistas): el motor no calcula "
                    + "riesgo sin gente, así que la " + que + " no cambia la cifra.";
            default -> "En esta celda el plan ya incluye el factor " + factor + " y el motor no lo suma dos veces: "
                    + "la " + que + " no agrega riesgo relativo aquí.";
        };
    }

    /** Borra las escenas más viejas que la retención. Devuelve cuántas borró. */
    public int purgar() {
        OffsetDateTime limite = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE).minusHours(retencionHoras);
        int borradas = escenaRepository.borrarAnterioresA(limite);
        if (borradas > 0) {
            log.info("Retención de escenas: {} borradas (más de {} h)", borradas, retencionHoras);
        }
        return borradas;
    }

    // ---- internos ----

    private List<Map<String, Object>> conObservado(
            List<Map<String, Object>> otras, Map<String, Object> base, Set<String> peligros) {
        Map<String, Object> fila = new LinkedHashMap<>(base);
        fila.put("peligros", new ArrayList<>(peligros));
        List<Map<String, Object>> todas = new ArrayList<>(otras);
        todas.add(fila);
        return todas;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> celda(Map<String, Object> simulacion, String zona, int hora) {
        Object celdas = simulacion.get("celdas");
        if (celdas instanceof List<?> lista) {
            for (Object o : lista) {
                if (o instanceof Map<?, ?> m && zona.equals(m.get("zona"))
                        && Integer.valueOf(hora).equals(m.get("hora"))) {
                    return (Map<String, Object>) m;
                }
            }
        }
        throw new MotorNoDisponibleException("La respuesta del motor no trae la celda " + zona + " " + hora + ":00");
    }

    private Map<String, Object> resumenCelda(Map<String, Object> celda) {
        Map<String, Object> r = new LinkedHashMap<>();
        for (String k : List.of("personas", "prob", "ic95", "prob_caida", "prob_golpe", "indice")) {
            if (celda.containsKey(k)) {
                r.put(k, celda.get(k));
            }
        }
        return r;
    }

    private double numero(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0.0;
    }

    /** Multiplicador y tipo de cada factor, leídos de /fuentes del motor: lo que sea `criterio` se dice criterio. */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> factoresCriterio(List<String> codigos) {
        Map<String, Object> fuentes = motorClient.obtenerFuentesEstricto();
        Map<String, Map<String, Object>> porId = new LinkedHashMap<>();
        if (fuentes.get("parametros") instanceof List<?> ps) {
            for (Object p : ps) {
                if (p instanceof Map<?, ?> m && m.get("id") instanceof String pid) {
                    porId.put(pid, (Map<String, Object>) m);
                }
            }
        }
        List<Map<String, Object>> salida = new ArrayList<>();
        for (String codigo : codigos) {
            String factor = FACTOR_POR_PELIGRO.get(codigo);
            Map<String, Object> p = factor == null ? null : porId.get(factor);
            if (p == null) {
                throw new MotorNoDisponibleException("El motor no informa la fuente del factor de '" + codigo + "'");
            }
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("codigo", codigo);
            f.put("factor", factor);
            f.put("multiplicador", p.get("valor"));
            f.put("tipo", p.get("tipo"));
            f.put("con_fuente", p.get("con_fuente"));
            f.put("fuente", p.get("fuente"));
            salida.add(f);
        }
        return salida;
    }

    private String mensajeAlerta(List<PeligroEscena> peligros, String zona) {
        boolean silla = peligros.stream().anyMatch(p -> "silla".equals(p.codigo()));
        boolean escalera = peligros.stream().anyMatch(p -> "escalera".equals(p.codigo()));
        String que = silla && escalera ? "Silla y escalera" : escalera ? "Escalera" : "Silla";
        return que + " en zona de paso en " + zona;
    }

    private EscenaEntity buscar(String id) {
        return escenaRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Escena no encontrada: " + id));
    }

    private EscenaResponse aRespuesta(EscenaEntity e) {
        return new EscenaResponse(
                e.getId(),
                "escena",
                ContratoConstantes.formatIso(e.getTs()),
                e.getCamara(),
                e.getFuente(),
                e.getZona(),
                e.getHora(),
                e.getAncho(),
                e.getAlto(),
                e.getFondoJpg(),
                e.getProfundidadPng(),
                e.getProfundidadAncho(),
                e.getProfundidadAlto(),
                parsePeligros(e.getPeligrosJson()),
                e.getModeloProfundidad(),
                true,
                e.isEsEjemplo(),
                e.getEstado(),
                e.getMotivo(),
                e.getAlertaId());
    }

    private String siguienteId(String empresaId) {
        AtomicLong secuencia = obtenerSecuenciaEmpresa(empresaId);
        String id;
        do {
            id = String.format("E-%04d", secuencia.incrementAndGet());
        } while (escenaRepository.existsById(id));
        return id;
    }

    private AtomicLong obtenerSecuenciaEmpresa(String empresaId) {
        AtomicLong seq = secuenciaPorEmpresa.get(empresaId);
        if (seq != null) {
            return seq;
        }
        Object lock = idLockPorEmpresa.computeIfAbsent(empresaId, k -> new Object());
        synchronized (lock) {
            seq = secuenciaPorEmpresa.get(empresaId);
            if (seq == null) {
                initSecuenciaEmpresa(empresaId);
                seq = secuenciaPorEmpresa.get(empresaId);
            }
            return seq;
        }
    }

    private List<PeligroEscena> parsePeligros(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<PeligroEscena> l = objectMapper.readValue(json, new TypeReference<List<PeligroEscena>>() {});
            return l != null ? l : List.of();
        } catch (Exception ex) {
            log.warn("No se pudo leer peligrosJson '{}': {}", json, ex.getMessage());
            return List.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("No se pudo serializar a JSON", ex);
        }
    }
}
