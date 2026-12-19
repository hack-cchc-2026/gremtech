package cl.gremtech.backend.plan;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.riesgo.RiesgoRealtimeService;
import cl.gremtech.backend.trabajador.TrabajadorService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class PlanPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(PlanPersistenceService.class);
    private static final String CARGADO_POR_DEFAULT = "oficina_tecnica";
    private static final int HISTORIAL_MIN_LIMIT = 1;
    private static final int HISTORIAL_MAX_LIMIT = 100;

    private final ExcelPlanParser excelPlanParser;
    private final PlanObraRepository planObraRepository;
    private final PlanActivoStore planActivoStore;
    private final TrabajadorService trabajadorService;
    private final RiesgoRealtimeService riesgoRealtimeService;
    private final ObjectMapper objectMapper;
    private final PlanProperties planProperties;

    private final Counter cargasOkCounter;
    private final Counter cargasErrorCounter;
    private final Counter validacionesCounter;
    private final Counter plantillasDescargasCounter;

    public PlanPersistenceService(
            ExcelPlanParser excelPlanParser,
            PlanObraRepository planObraRepository,
            PlanActivoStore planActivoStore,
            TrabajadorService trabajadorService,
            RiesgoRealtimeService riesgoRealtimeService,
            ObjectMapper objectMapper,
            PlanProperties planProperties,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this.excelPlanParser = excelPlanParser;
        this.planObraRepository = planObraRepository;
        this.planActivoStore = planActivoStore;
        this.trabajadorService = trabajadorService;
        this.riesgoRealtimeService = riesgoRealtimeService;
        this.objectMapper = objectMapper;
        this.planProperties = planProperties;

        MeterRegistry registry = meterRegistryProvider == null ? null : meterRegistryProvider.getIfAvailable();
        if (registry != null) {
            this.cargasOkCounter = Counter.builder("gremtech.plan.cargas.ok")
                    .description("Cargas exitosas de plan de obra desde Excel")
                    .register(registry);
            this.cargasErrorCounter = Counter.builder("gremtech.plan.cargas.error")
                    .description("Cargas rechazadas o con error de plan de obra desde Excel")
                    .register(registry);
            this.validacionesCounter = Counter.builder("gremtech.plan.validaciones")
                    .description("Validaciones de plan de obra ejecutadas sin guardar")
                    .register(registry);
            this.plantillasDescargasCounter = Counter.builder("gremtech.plan.plantillas.descargas")
                    .description("Descargas de plantilla Excel del plan de obra")
                    .register(registry);
        } else {
            this.cargasOkCounter = null;
            this.cargasErrorCounter = null;
            this.validacionesCounter = null;
            this.plantillasDescargasCounter = null;
        }
    }

    public Map<String, Object> validarSinGuardar(byte[] bytes, String nombreArchivo, boolean estricto) {
        incrementar(validacionesCounter);
        ExcelPlanParser.ParseResult result = excelPlanParser.parse(bytes, nombreArchivo, estricto);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", result.ok());
        resp.put("guardado", false);
        resp.put("errores", nullSafeList(result.errores()));
        resp.put("errores_detalle", nullSafeList(result.erroresDetalle()));
        resp.put("errores_por_hoja", nullSafeMap(result.erroresPorHoja()));
        resp.put("advertencias", nullSafeList(result.advertencias()));
        resp.put("advertencias_detalle", nullSafeList(result.advertenciasDetalle()));
        resp.put("resumen", nullSafeMap(result.resumen()));
        resp.put("plan", result.plan());
        return resp;
    }

    @Transactional
    public Map<String, Object> cargarYAlmacenar(
            byte[] bytes,
            String nombreArchivo,
            boolean estricto,
            String cargadoPor
    ) {
        ExcelPlanParser.ParseResult result = excelPlanParser.parse(bytes, nombreArchivo, estricto);
        if (!result.ok()) {
            incrementar(cargasErrorCounter);
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("ok", false);
            resp.put("errores", nullSafeList(result.errores()));
            resp.put("errores_detalle", nullSafeList(result.erroresDetalle()));
            resp.put("errores_por_hoja", nullSafeMap(result.erroresPorHoja()));
            resp.put("advertencias", nullSafeList(result.advertencias()));
            resp.put("advertencias_detalle", nullSafeList(result.advertenciasDetalle()));
            resp.put("resumen", nullSafeMap(result.resumen()));
            resp.put("almacenamiento", null);
            resp.put("plan", null);
            return resp;
        }

        Map<String, Object> plan = result.plan() == null ? Map.of() : result.plan();
        List<String> advertencias = nullSafeList(result.advertencias());
        List<PlanValidationIssue> advertenciasDetalle = nullSafeList(result.advertenciasDetalle());
        int advertenciasCount = advertenciasDetalle.isEmpty() ? advertencias.size() : advertenciasDetalle.size();

        Map<String, Object> almacenamiento = almacenarPlanValido(
                plan, advertenciasCount, advertenciasDetalle, calcularSha256Hex(bytes), nombreArchivo, cargadoPor, "excel");
        incrementar(cargasOkCounter);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", true);
        resp.put("errores", List.of());
        resp.put("errores_detalle", List.of());
        resp.put("errores_por_hoja", Map.of());
        resp.put("advertencias", advertencias);
        resp.put("advertencias_detalle", advertenciasDetalle);
        resp.put("resumen", nullSafeMap(result.resumen()));
        resp.put("almacenamiento", almacenamiento);
        resp.put("plan", plan);
        return resp;
    }

    /**
     * Guarda como nueva versión activa un plan que no viene de un Excel (por ejemplo, el plan activo con
     * las zonas confirmadas desde un plano, contrato v1.4). Sincroniza trabajadores y recalcula el riesgo.
     */
    @Transactional
    public Map<String, Object> guardarPlanDerivado(
            Map<String, Object> plan, String origen, String nombreArchivo, String cargadoPor
    ) {
        String checksum = calcularSha256Hex(serializarJson(plan, "plan").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return almacenarPlanValido(plan, 0, List.of(), checksum, nombreArchivo, cargadoPor, origen);
    }

    private Map<String, Object> almacenarPlanValido(
            Map<String, Object> plan,
            int advertenciasCount,
            List<PlanValidationIssue> advertenciasDetalle,
            String checksum,
            String nombreArchivo,
            String cargadoPor,
            String origen
    ) {
        String obraId = extraerObraCampo(plan, "id");
        String obraNombre = extraerObraCampo(plan, "nombre");
        String fechaStr = extraerObraCampo(plan, "fecha");
        LocalDate fechaPlan = parseFechaSilencioso(fechaStr);

        int zonasCount = contarElementos(plan, "zonas");
        int cuadrillasCount = contarElementos(plan, "cuadrillas");
        int maquinasCount = contarElementos(plan, "maquinas");
        int tareasCount = contarElementos(plan, "tareas");
        int trabajadoresCount = contarElementos(plan, "trabajadores");

        String nombreArchivoLimpio = trimToNull(nombreArchivo);
        String cargadoPorEfectivo = trimToNull(cargadoPor);
        if (cargadoPorEfectivo == null) {
            cargadoPorEfectivo = CARGADO_POR_DEFAULT;
        }

        Map<String, Object> almacenamiento;
        if (planProperties.isPersistirEnBd()) {
            List<PlanObraEntity> previos = planObraRepository.findByActivoTrue();
            if (!previos.isEmpty()) {
                for (PlanObraEntity previo : previos) {
                    previo.setActivo(false);
                }
                planObraRepository.saveAll(previos);
            }

            PlanObraEntity entity = new PlanObraEntity();
            entity.setVersion(planObraRepository.findMaxVersion() + 1);
            entity.setActivo(true);
            entity.setOrigen(origen);
            entity.setObraId(obraId);
            entity.setObraNombre(obraNombre);
            entity.setFechaPlan(fechaPlan);
            entity.setNombreArchivo(nombreArchivoLimpio);
            entity.setChecksumSha256(checksum);
            entity.setZonasCount(zonasCount);
            entity.setCuadrillasCount(cuadrillasCount);
            entity.setMaquinasCount(maquinasCount);
            entity.setTareasCount(tareasCount);
            entity.setTrabajadoresCount(trabajadoresCount);
            entity.setAdvertenciasCount(advertenciasCount);
            entity.setPlanJson(serializarJson(plan, "plan"));
            entity.setAdvertenciasJson(serializarJson(advertenciasDetalle, "advertencias"));
            entity.setCargadoPor(cargadoPorEfectivo);
            entity.setCreadoEn(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));

            PlanObraEntity saved = planObraRepository.saveAndFlush(entity);
            planActivoStore.actualizarPlan(plan, saved.getId(), saved.getVersion(), saved.getOrigen());

            almacenamiento = toResumenMap(saved);
            almacenamiento.put("persistido_en_bd", true);
        } else {
            planActivoStore.actualizarPlan(plan, null, null, "en_memoria");

            almacenamiento = new LinkedHashMap<>();
            almacenamiento.put("plan_id", null);
            almacenamiento.put("version", null);
            almacenamiento.put("activo", true);
            almacenamiento.put("obra_id", obraId);
            almacenamiento.put("obra_nombre", obraNombre);
            almacenamiento.put("fecha", fechaPlan != null ? fechaPlan.toString() : fechaStr);
            almacenamiento.put("origen", "en_memoria");
            almacenamiento.put("nombre_archivo", nombreArchivoLimpio);
            almacenamiento.put("checksum_sha256", checksum);
            almacenamiento.put("zonas", zonasCount);
            almacenamiento.put("cuadrillas", cuadrillasCount);
            almacenamiento.put("maquinas", maquinasCount);
            almacenamiento.put("tareas", tareasCount);
            almacenamiento.put("trabajadores", trabajadoresCount);
            almacenamiento.put("advertencias_count", advertenciasCount);
            almacenamiento.put("cargado_por", cargadoPorEfectivo);
            almacenamiento.put("creado_en", ContratoConstantes.nowIso());
            almacenamiento.put("persistido_en_bd", false);
        }

        trabajadorService.sincronizarDesdePlan(plan);
        riesgoRealtimeService.invalidarYRecalcular("plan", fechaPlan);
        return almacenamiento;
    }

    public Map<String, Object> obtenerEstadoPlanActivo() {
        long versionesAlmacenadas = planObraRepository.count();
        Long planPersistidoId = planActivoStore.getPlanPersistidoId();
        if (planPersistidoId != null) {
            Optional<PlanObraEntity> entityOpt = planObraRepository.findById(planPersistidoId)
                    .or(planObraRepository::findFirstByActivoTrueOrderByIdDesc);
            if (entityOpt.isPresent()) {
                Map<String, Object> estado = toResumenMap(entityOpt.get());
                estado.put("persistido_en_bd", true);
                estado.put("versiones_almacenadas", versionesAlmacenadas);
                return estado;
            }
        }

        Map<String, Object> plan = planActivoStore.getPlan();
        Map<String, Object> estado = new LinkedHashMap<>();
        estado.put("plan_id", null);
        estado.put("version", null);
        estado.put("activo", true);
        estado.put("obra_id", extraerObraCampo(plan, "id"));
        estado.put("obra_nombre", extraerObraCampo(plan, "nombre"));
        estado.put("fecha", extraerObraCampo(plan, "fecha"));
        estado.put("origen", planActivoStore.getOrigenActivo());
        estado.put("nombre_archivo", null);
        estado.put("checksum_sha256", null);
        estado.put("zonas", contarElementos(plan, "zonas"));
        estado.put("cuadrillas", contarElementos(plan, "cuadrillas"));
        estado.put("maquinas", contarElementos(plan, "maquinas"));
        estado.put("tareas", contarElementos(plan, "tareas"));
        estado.put("trabajadores", contarElementos(plan, "trabajadores"));
        estado.put("advertencias_count", 0);
        estado.put("cargado_por", null);
        estado.put("creado_en", null);
        estado.put("persistido_en_bd", false);
        estado.put("versiones_almacenadas", versionesAlmacenadas);
        return estado;
    }

    public List<Map<String, Object>> listarHistorial(Integer limit) {
        int rawLimit = limit == null ? planProperties.getHistorialDefaultLimit() : limit;
        int limiteEfectivo = Math.max(HISTORIAL_MIN_LIMIT, Math.min(rawLimit, HISTORIAL_MAX_LIMIT));
        return planObraRepository.findAllByOrderByIdDesc().stream()
                .limit(limiteEfectivo)
                .map(this::toResumenMap)
                .toList();
    }

    public Map<String, Object> obtenerPlanPorId(Long id) {
        PlanObraEntity entity = planObraRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Plan no encontrado: " + id));
        Map<String, Object> resp = toResumenMap(entity);
        resp.put("advertencias_detalle", deserializarAdvertencias(entity.getAdvertenciasJson()));
        resp.put("plan", deserializarPlan(entity.getPlanJson(), id));
        return resp;
    }

    @Transactional
    public Map<String, Object> activarPlanPorId(Long id) {
        PlanObraEntity entity = planObraRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Plan no encontrado: " + id));
        Map<String, Object> plan = deserializarPlan(entity.getPlanJson(), id);

        List<PlanObraEntity> activos = planObraRepository.findByActivoTrue();
        for (PlanObraEntity activo : activos) {
            if (!Objects.equals(activo.getId(), entity.getId())) {
                activo.setActivo(false);
            }
        }
        if (!activos.isEmpty()) {
            planObraRepository.saveAll(activos);
        }
        entity.setActivo(true);
        PlanObraEntity saved = planObraRepository.saveAndFlush(entity);

        planActivoStore.actualizarPlan(plan, saved.getId(), saved.getVersion(), saved.getOrigen());
        trabajadorService.sincronizarDesdePlan(plan);
        riesgoRealtimeService.invalidarYRecalcular("plan", saved.getFechaPlan());

        Map<String, Object> almacenamiento = toResumenMap(saved);
        almacenamiento.put("persistido_en_bd", true);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", true);
        resp.put("restaurado", true);
        resp.putAll(toResumenMap(saved));
        resp.put("advertencias_detalle", deserializarAdvertencias(saved.getAdvertenciasJson()));
        resp.put("almacenamiento", almacenamiento);
        resp.put("plan", plan);
        return resp;
    }

    public void registrarDescargaPlantilla() {
        incrementar(plantillasDescargasCounter);
    }

    private Map<String, Object> toResumenMap(PlanObraEntity entity) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("plan_id", entity.getId());
        map.put("version", entity.getVersion());
        map.put("activo", entity.isActivo());
        map.put("obra_id", entity.getObraId());
        map.put("obra_nombre", entity.getObraNombre());
        map.put("fecha", entity.getFechaPlan() != null ? entity.getFechaPlan().toString() : null);
        map.put("origen", entity.getOrigen());
        map.put("nombre_archivo", entity.getNombreArchivo());
        map.put("checksum_sha256", entity.getChecksumSha256());
        map.put("zonas", entity.getZonasCount());
        map.put("cuadrillas", entity.getCuadrillasCount());
        map.put("maquinas", entity.getMaquinasCount());
        map.put("tareas", entity.getTareasCount());
        map.put("trabajadores", entity.getTrabajadoresCount());
        map.put("advertencias_count", entity.getAdvertenciasCount());
        map.put("cargado_por", entity.getCargadoPor());
        map.put("creado_en", ContratoConstantes.formatIso(entity.getCreadoEn()));
        return map;
    }

    private String serializarJson(Object value, String etiqueta) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("No se pudo serializar " + etiqueta + " del plan a JSON", ex);
        }
    }

    private Map<String, Object> deserializarPlan(String planJson, Long id) {
        if (planJson == null || planJson.isBlank()) {
            throw new IllegalStateException("El plan almacenado id=" + id + " no contiene plan_json");
        }
        try {
            Map<String, Object> loaded = objectMapper.readValue(
                    planJson,
                    new TypeReference<Map<String, Object>>() {}
            );
            return loaded == null ? Map.of() : loaded;
        } catch (Exception ex) {
            throw new IllegalStateException("No se pudo deserializar plan_json del plan id=" + id, ex);
        }
    }

    private List<PlanValidationIssue> deserializarAdvertencias(String advertenciasJson) {
        if (advertenciasJson == null || advertenciasJson.isBlank()) {
            return List.of();
        }
        try {
            List<PlanValidationIssue> items = objectMapper.readValue(
                    advertenciasJson,
                    new TypeReference<List<PlanValidationIssue>>() {}
            );
            return items == null ? List.of() : items;
        } catch (Exception ex) {
            log.warn("No se pudo deserializar advertencias_json del plan: {}", ex.getMessage());
            return List.of();
        }
    }

    private String calcularSha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes == null ? new byte[0] : bytes);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible", ex);
        }
    }

    private String extraerObraCampo(Map<String, Object> plan, String campo) {
        if (plan == null) {
            return null;
        }
        Object obraObj = plan.get("obra");
        if (!(obraObj instanceof Map<?, ?> obraMap)) {
            return null;
        }
        Object valor = obraMap.get(campo);
        return valor == null ? null : trimToNull(valor.toString());
    }

    private int contarElementos(Map<String, Object> plan, String clave) {
        if (plan == null) {
            return 0;
        }
        Object obj = plan.get(clave);
        return (obj instanceof List<?> list) ? list.size() : 0;
    }

    private LocalDate parseFechaSilencioso(String fechaStr) {
        if (fechaStr == null || fechaStr.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(fechaStr.trim());
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private <T> List<T> nullSafeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    private <K, V> Map<K, V> nullSafeMap(Map<K, V> map) {
        return map == null ? Map.of() : map;
    }

    private void incrementar(Counter counter) {
        if (counter != null) {
            counter.increment();
        }
    }
}
