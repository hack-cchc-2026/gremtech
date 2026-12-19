package cl.gremtech.backend.clima;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.Map;

public record ClimaHoraDto(
        int hora,
        @JsonProperty("temperatura_c") double temperaturaC,
        double humedad
) {
    public Map<String, Object> toMotorMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("hora", hora);
        map.put("temperatura_c", temperaturaC);
        map.put("humedad", humedad);
        return map;
    }
}
