package cl.gremtech.backend.clima;

import cl.gremtech.backend.common.ContratoConstantes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

@Component
public class OpenMeteoClient {

    private static final Logger log = LoggerFactory.getLogger(OpenMeteoClient.class);
    private static final int HORA_INICIO = 8;
    private static final int HORA_FIN = 17;

    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final String baseUrl;
    private final double latitud;
    private final double longitud;
    private final String timezone;
    private final boolean enabled;

    public record PronosticoResultado(String fechaPronostico, List<ClimaHoraDto> horas) {
    }

    public OpenMeteoClient(
            ObjectMapper objectMapper,
            @Value("${gremtech.clima.open-meteo.base-url:https://api.open-meteo.com}") String baseUrl,
            @Value("${gremtech.clima.open-meteo.latitud:-33.4086}") double latitud,
            @Value("${gremtech.clima.open-meteo.longitud:-70.5673}") double longitud,
            @Value("${gremtech.clima.open-meteo.timezone:America/Santiago}") String timezone,
            @Value("${gremtech.clima.open-meteo.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${gremtech.clima.open-meteo.read-timeout-ms:5000}") int readTimeoutMs,
            @Value("${gremtech.clima.open-meteo.enabled:true}") boolean enabled
    ) {
        this.objectMapper = objectMapper;
        this.baseUrl = normalizarBaseUrl(baseUrl);
        this.latitud = latitud;
        this.longitud = longitud;
        this.timezone = timezone;
        this.enabled = enabled;

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(Math.max(100, connectTimeoutMs)));
        requestFactory.setReadTimeout(Duration.ofMillis(Math.max(100, readTimeoutMs)));
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    public Optional<PronosticoResultado> obtenerPronostico(String fechaSolicitada) {
        if (!enabled || baseUrl.isBlank()) {
            return Optional.empty();
        }

        try {
            URI uri = UriComponentsBuilder.fromUriString(baseUrl)
                    .path("/v1/forecast")
                    .queryParam("latitude", formatearCoordenada(latitud))
                    .queryParam("longitude", formatearCoordenada(longitud))
                    .queryParam("hourly", "temperature_2m,relative_humidity_2m")
                    .queryParam("timezone", timezone)
                    .queryParam("forecast_days", 2)
                    .build()
                    .encode()
                    .toUri();

            String responseJson = restClient.get()
                    .uri(uri)
                    .retrieve()
                    .body(String.class);

            if (responseJson == null || responseJson.isBlank()) {
                log.warn("Respuesta vacia desde Open-Meteo ({}).", uri);
                return Optional.empty();
            }

            return parsearRespuesta(responseJson, fechaSolicitada);
        } catch (Exception ex) {
            log.warn("No se pudo obtener pronostico de Open-Meteo ({}). Se usara fallback local.", ex.getMessage());
            return Optional.empty();
        }
    }

    public double getLatitud() {
        return latitud;
    }

    public double getLongitud() {
        return longitud;
    }

    public String getTimezone() {
        return timezone;
    }

    public boolean isEnabled() {
        return enabled;
    }

    private Optional<PronosticoResultado> parsearRespuesta(String responseJson, String fechaSolicitada) {
        JsonNode root = objectMapper.readTree(responseJson);
        JsonNode hourly = root.get("hourly");
        if (hourly == null) {
            log.warn("Respuesta de Open-Meteo sin bloque 'hourly'.");
            return Optional.empty();
        }

        JsonNode times = hourly.get("time");
        JsonNode temps = hourly.get("temperature_2m");
        JsonNode hums = hourly.get("relative_humidity_2m");

        if (times == null || !times.isArray()
                || temps == null || !temps.isArray()
                || hums == null || !hums.isArray()) {
            log.warn("Respuesta de Open-Meteo con arreglos horarios incompletos.");
            return Optional.empty();
        }

        int len = Math.min(times.size(), Math.min(temps.size(), hums.size()));
        Map<String, Map<Integer, ClimaHoraDto>> porFecha = new TreeMap<>();

        for (int i = 0; i < len; i++) {
            JsonNode timeNode = times.get(i);
            JsonNode tempNode = temps.get(i);
            JsonNode humNode = hums.get(i);

            if (timeNode == null || !timeNode.isString()
                    || tempNode == null || !tempNode.isNumber()
                    || humNode == null || !humNode.isNumber()) {
                continue;
            }

            LocalDateTime dt;
            try {
                dt = LocalDateTime.parse(timeNode.asString().trim());
            } catch (DateTimeParseException ex) {
                continue;
            }

            int hora = dt.getHour();
            if (hora < HORA_INICIO || hora > HORA_FIN) {
                continue;
            }

            double temperatura = tempNode.asDouble();
            double humedad = humNode.asDouble();
            if (!Double.isFinite(temperatura) || !Double.isFinite(humedad)) {
                continue;
            }

            double humedadAcotada = Math.max(0.0, Math.min(100.0, humedad));
            String fecha = dt.toLocalDate().toString();
            porFecha.computeIfAbsent(fecha, k -> new HashMap<>())
                    .put(hora, new ClimaHoraDto(hora, temperatura, humedadAcotada));
        }

        String fechaElegida = seleccionarFecha(porFecha, fechaSolicitada);
        if (fechaElegida == null) {
            log.warn("Respuesta de Open-Meteo sin dia completo para las horas {}..{}.", HORA_INICIO, HORA_FIN);
            return Optional.empty();
        }

        Map<Integer, ClimaHoraDto> horasMap = porFecha.get(fechaElegida);
        List<ClimaHoraDto> horasOrdenadas = new ArrayList<>(HORA_FIN - HORA_INICIO + 1);
        for (int h = HORA_INICIO; h <= HORA_FIN; h++) {
            horasOrdenadas.add(horasMap.get(h));
        }

        return Optional.of(new PronosticoResultado(fechaElegida, List.copyOf(horasOrdenadas)));
    }

    private String seleccionarFecha(Map<String, Map<Integer, ClimaHoraDto>> porFecha, String fechaSolicitada) {
        if (fechaSolicitada != null && !fechaSolicitada.isBlank()) {
            String solicitada = fechaSolicitada.trim();
            if (tieneJornadaCompleta(porFecha.get(solicitada))) {
                return solicitada;
            }
        }

        String hoyChile = LocalDate.now(ContratoConstantes.ZONA_CHILE).toString();
        if (tieneJornadaCompleta(porFecha.get(hoyChile))) {
            return hoyChile;
        }

        for (Map.Entry<String, Map<Integer, ClimaHoraDto>> entry : porFecha.entrySet()) {
            if (tieneJornadaCompleta(entry.getValue())) {
                return entry.getKey();
            }
        }

        return null;
    }

    private boolean tieneJornadaCompleta(Map<Integer, ClimaHoraDto> horas) {
        if (horas == null) {
            return false;
        }
        for (int h = HORA_INICIO; h <= HORA_FIN; h++) {
            if (!horas.containsKey(h)) {
                return false;
            }
        }
        return true;
    }

    private String normalizarBaseUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private String formatearCoordenada(double valor) {
        return BigDecimal.valueOf(valor).stripTrailingZeros().toPlainString();
    }
}
