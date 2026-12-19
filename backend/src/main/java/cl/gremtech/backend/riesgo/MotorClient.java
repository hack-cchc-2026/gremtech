package cl.gremtech.backend.riesgo;

import cl.gremtech.backend.clima.ClimaService;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.MotorNoDisponibleException;
import cl.gremtech.backend.evento.ObservacionEntity;
import cl.gremtech.backend.evento.ObservacionRepository;
import cl.gremtech.backend.plan.PlanActivoStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class MotorClient {

    private static final Logger log = LoggerFactory.getLogger(MotorClient.class);
    private static final int SIMULAR_N_SIM = 5000;
    private static final int OPTIMIZAR_N_SIM = 2000;
    private static final int SEMILLA_DEFAULT = 42;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final PlanActivoStore planActivoStore;
    private final ObservacionRepository observacionRepository;
    private final ClimaService climaService;

    public MotorClient(
            ObjectMapper objectMapper,
            PlanActivoStore planActivoStore,
            ObservacionRepository observacionRepository,
            ClimaService climaService,
            @Value("${gremtech.motor.base-url:http://localhost:8000}") String motorBaseUrl,
            @Value("${gremtech.motor.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${gremtech.motor.read-timeout-ms:10000}") int readTimeoutMs
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(Math.max(100, connectTimeoutMs)));
        requestFactory.setReadTimeout(Duration.ofMillis(Math.max(100, readTimeoutMs)));
        this.restClient = RestClient.builder()
                .baseUrl(motorBaseUrl)
                .requestFactory(requestFactory)
                .build();
        this.objectMapper = objectMapper;
        this.planActivoStore = planActivoStore;
        this.observacionRepository = observacionRepository;
        this.climaService = climaService;
    }

    public List<Map<String, Object>> construirObservado() {
        return construirObservado(null);
    }

    public List<Map<String, Object>> construirObservado(String fechaFiltro) {
        LocalDate fechaObjetivo = null;
        if (fechaFiltro != null && !fechaFiltro.isBlank()) {
            try {
                fechaObjetivo = LocalDate.parse(fechaFiltro.trim());
            } catch (DateTimeParseException ignored) {
                log.warn("Formato de fecha invalido en filtro de riesgo: {}", fechaFiltro);
            }
        }

        List<ObservacionEntity> ultimas = (fechaObjetivo != null)
                ? observacionRepository.findUltimasPorZonaYHoraPorFecha(fechaObjetivo)
                : observacionRepository.findUltimasPorZonaYHora();

        List<Map<String, Object>> observado = new ArrayList<>();
        for (ObservacionEntity obs : ultimas) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("zona", obs.getZona());
            item.put("hora", obs.getHora());
            item.put("ts", ContratoConstantes.formatIso(obs.getTs()));
            item.put("personas", obs.getPersonasCount());
            item.put("no_identificadas", obs.getNoIdentificadas());
            item.put("sin_casco", obs.getSinCasco());
            item.put("sin_chaleco", obs.getSinChaleco());
            item.put("cerca_de_peligro", obs.getCercaDePeligro());
            item.put("peligros", extraerPeligros(obs.getPayloadJson()));
            item.put("temperatura_c", obs.getTemperaturaC());
            item.put("humedad", obs.getHumedad());
            observado.add(item);
        }
        return observado;
    }

    public Map<String, Object> simular(Map<String, Object> plan, List<Map<String, Object>> observado) {
        return simular(plan, observado, null);
    }

    public Map<String, Object> simular(
            Map<String, Object> plan,
            List<Map<String, Object>> observado,
            String fecha
    ) {
        if (plan == null || plan.isEmpty()) {
            log.warn("Plan nulo o vacio en /simular. Usando fallback simular_respuesta.json");
            return leerEjemploJson("simular_respuesta.json");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("plan", plan);
        payload.put("observado", observado == null ? List.of() : observado);
        payload.put("clima", climaService.obtenerClimaParaMotor(fecha));
        payload.put("n_sim", SIMULAR_N_SIM);
        payload.put("semilla", SEMILLA_DEFAULT);

        try {
            String requestJson = objectMapper.writeValueAsString(payload);
            String responseJson = restClient.post()
                    .uri("/simular")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestJson)
                    .retrieve()
                    .body(String.class);
            if (responseJson != null && !responseJson.isBlank()) {
                return objectMapper.readValue(responseJson, new TypeReference<Map<String, Object>>() {});
            }
        } catch (Exception ex) {
            log.warn("No se pudo conectar al motor /simular ({}). Usando fallback simular_respuesta.json", ex.getMessage());
        }

        return leerEjemploJson("simular_respuesta.json");
    }

    /**
     * Igual que {@link #simular} pero sin respaldo: si el motor no responde, o respondió un ejemplo,
     * lanza {@link MotorNoDisponibleException}. Para pantallas que muestran cifras (impacto de una escena).
     */
    public Map<String, Object> simularEstricto(
            Map<String, Object> plan,
            List<Map<String, Object>> observado,
            String fecha
    ) {
        if (plan == null || plan.isEmpty()) {
            throw new MotorNoDisponibleException("No hay plan activo: el motor no puede simular");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("plan", plan);
        payload.put("observado", observado == null ? List.of() : observado);
        payload.put("clima", climaService.obtenerClimaParaMotor(fecha));
        payload.put("n_sim", SIMULAR_N_SIM);
        payload.put("semilla", SEMILLA_DEFAULT);

        Map<String, Object> respuesta = llamarMotor("/simular", payload);
        if (Boolean.TRUE.equals(respuesta.get("es_ejemplo"))) {
            throw new MotorNoDisponibleException("El motor respondió un ejemplo, no una simulación real");
        }
        return respuesta;
    }

    /** `GET /fuentes` del motor, sin respaldo: el valor y el tipo (`criterio` o con fuente) de cada parámetro. */
    public Map<String, Object> obtenerFuentesEstricto() {
        try {
            String json = restClient.get().uri("/fuentes").retrieve().body(String.class);
            if (json == null || json.isBlank()) {
                throw new MotorNoDisponibleException("El motor respondió /fuentes vacío");
            }
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (MotorNoDisponibleException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new MotorNoDisponibleException("No se pudo consultar /fuentes del motor: " + ex.getMessage(), ex);
        }
    }

    private Map<String, Object> llamarMotor(String ruta, Map<String, Object> payload) {
        try {
            String responseJson = restClient.post()
                    .uri(ruta)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writeValueAsString(payload))
                    .retrieve()
                    .body(String.class);
            if (responseJson == null || responseJson.isBlank()) {
                throw new MotorNoDisponibleException("El motor respondió " + ruta + " vacío");
            }
            return objectMapper.readValue(responseJson, new TypeReference<Map<String, Object>>() {});
        } catch (MotorNoDisponibleException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new MotorNoDisponibleException("No se pudo conectar al motor " + ruta + ": " + ex.getMessage(), ex);
        }
    }

    public Map<String, Object> optimizar(
            Map<String, Object> plan,
            List<Map<String, Object>> observado,
            double atrasoMaxH
    ) {
        return optimizar(plan, observado, atrasoMaxH, null);
    }

    public Map<String, Object> optimizar(
            Map<String, Object> plan,
            List<Map<String, Object>> observado,
            double atrasoMaxH,
            String fecha
    ) {
        if (plan == null || plan.isEmpty()) {
            log.warn("Plan nulo o vacio en /optimizar. Usando fallback optimizar_respuesta.json");
            return leerEjemploJson("optimizar_respuesta.json");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("plan", plan);
        payload.put("observado", observado == null ? List.of() : observado);
        payload.put("clima", climaService.obtenerClimaParaMotor(fecha));
        payload.put("atraso_max_h", atrasoMaxH);
        payload.put("n_sim", OPTIMIZAR_N_SIM);
        payload.put("semilla", SEMILLA_DEFAULT);

        try {
            String requestJson = objectMapper.writeValueAsString(payload);
            String responseJson = restClient.post()
                    .uri("/optimizar")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestJson)
                    .retrieve()
                    .body(String.class);
            if (responseJson != null && !responseJson.isBlank()) {
                return objectMapper.readValue(responseJson, new TypeReference<Map<String, Object>>() {});
            }
        } catch (Exception ex) {
            log.warn("No se pudo conectar al motor /optimizar ({}). Usando fallback optimizar_respuesta.json", ex.getMessage());
        }

        return leerEjemploJson("optimizar_respuesta.json");
    }

    private List<String> extraerPeligros(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            JsonNode peligrosNode = root.get("peligros");
            if (peligrosNode == null || !peligrosNode.isArray()) {
                return List.of();
            }
            Set<String> codigos = new LinkedHashSet<>();
            for (JsonNode item : peligrosNode) {
                String normalizado = null;
                if (item.isString()) {
                    normalizado = normalizarCodigoPeligro(item.asString());
                } else if (item.isObject() && item.hasNonNull("codigo")) {
                    normalizado = normalizarCodigoPeligro(item.get("codigo").asString());
                }
                if (normalizado != null) {
                    codigos.add(normalizado);
                }
            }
            return new ArrayList<>(codigos);
        } catch (Exception ex) {
            log.debug("No se pudieron extraer peligros de payloadJson: {}", ex.getMessage());
            return List.of();
        }
    }

    private String normalizarCodigoPeligro(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String codigo = raw.trim();
        if ("PELIGRO:ZANJA".equals(codigo)) {
            codigo = "PELIGRO:CAIDA";
        } else if ("MAQ:EXCAVADORA".equals(codigo)) {
            codigo = "PELIGRO:CARGA";
        }
        return ContratoConstantes.PELIGROS_V1_1.contains(codigo) ? codigo : null;
    }

    private Map<String, Object> leerEjemploJson(String filename) {
        Path file = planActivoStore.getEjemplosDir().resolve(filename);
        if (!Files.exists(file)) {
            log.error("No se encontro archivo fallback {}", file);
            return Map.of();
        }
        try {
            return objectMapper.readValue(file.toFile(), new TypeReference<Map<String, Object>>() {});
        } catch (Exception ex) {
            log.error("Error leyendo fallback {}: {}", file, ex.getMessage());
            return Map.of();
        }
    }
}
