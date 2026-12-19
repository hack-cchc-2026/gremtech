package cl.gremtech.backend.riesgo;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.evento.ObservacionEntity;
import cl.gremtech.backend.evento.ObservacionRepository;
import cl.gremtech.backend.plan.PlanActivoStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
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

    public MotorClient(
            ObjectMapper objectMapper,
            PlanActivoStore planActivoStore,
            ObservacionRepository observacionRepository,
            @Value("${gremtech.motor.base-url:http://localhost:8000}") String motorBaseUrl
    ) {
        this.restClient = RestClient.builder().baseUrl(motorBaseUrl).build();
        this.objectMapper = objectMapper;
        this.planActivoStore = planActivoStore;
        this.observacionRepository = observacionRepository;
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

        List<ObservacionEntity> recientes = observacionRepository.findTop50ByOrderByTsDesc();
        Map<String, ObservacionEntity> ultimaPorZonaHora = new LinkedHashMap<>();

        for (ObservacionEntity obs : recientes) {
            if (obs.getZona() == null || obs.getHora() == null) {
                continue;
            }
            if (obs.getHora() < 8 || obs.getHora() > 17) {
                continue;
            }
            if (fechaObjetivo != null && obs.getFecha() != null && !fechaObjetivo.equals(obs.getFecha())) {
                continue;
            }
            String key = obs.getZona() + "#" + obs.getHora();
            ultimaPorZonaHora.putIfAbsent(key, obs);
        }

        List<Map<String, Object>> observado = new ArrayList<>();
        for (ObservacionEntity obs : ultimaPorZonaHora.values()) {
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
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("plan", plan);
        payload.put("observado", observado == null ? List.of() : observado);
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

    public Map<String, Object> optimizar(
            Map<String, Object> plan,
            List<Map<String, Object>> observado,
            double atrasoMaxH
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("plan", plan);
        payload.put("observado", observado == null ? List.of() : observado);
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
                if (item.isString()) {
                    String codigo = item.asString();
                    if (!codigo.isBlank()) {
                        codigos.add(codigo);
                    }
                } else if (item.isObject() && item.hasNonNull("codigo")) {
                    String codigo = item.get("codigo").asString();
                    if (!codigo.isBlank()) {
                        codigos.add(codigo);
                    }
                }
            }
            return new ArrayList<>(codigos);
        } catch (Exception ex) {
            log.debug("No se pudieron extraer peligros de payloadJson: {}", ex.getMessage());
            return List.of();
        }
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
