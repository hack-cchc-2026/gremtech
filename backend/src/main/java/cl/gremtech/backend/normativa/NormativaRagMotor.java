package cl.gremtech.backend.normativa;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * RAG documental del motor ({@code POST /buscar_normativa}, pgvector sobre PDF normativos).
 * Es opcional: si está apagado, el motor no responde, contesta 503 o no hay evidencia, devuelve
 * vacío y quien llama usa la búsqueda por palabras de {@link NormativaService}. Nunca lanza.
 */
@Component
public class NormativaRagMotor {

    private static final Logger log = LoggerFactory.getLogger(NormativaRagMotor.class);
    private static final int FRAGMENTO_MAX = 320;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final boolean habilitado;

    public NormativaRagMotor(
            ObjectMapper objectMapper,
            @Value("${gremtech.motor.base-url:http://localhost:8000}") String motorBaseUrl,
            @Value("${gremtech.normativa.rag-motor:true}") boolean habilitado,
            @Value("${gremtech.normativa.rag-timeout-ms:3000}") int timeoutMs
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(Math.max(100, Math.min(timeoutMs, 2000))));
        requestFactory.setReadTimeout(Duration.ofMillis(Math.max(100, timeoutMs)));
        this.restClient = RestClient.builder().baseUrl(motorBaseUrl).requestFactory(requestFactory).build();
        this.objectMapper = objectMapper;
        this.habilitado = habilitado;
    }

    /** Citas {fuente, referencia, fragmento} del RAG del motor, o vacío si no hay evidencia o no responde. */
    public Optional<List<Map<String, Object>>> buscar(String consulta, int limite) {
        if (!habilitado || consulta == null || consulta.isBlank() || limite < 1) {
            return Optional.empty();
        }
        try {
            Map<String, Object> peticion = new LinkedHashMap<>();
            peticion.put("consulta", consulta.length() > 2000 ? consulta.substring(0, 2000) : consulta);
            peticion.put("limite", Math.min(limite, 20));
            String cuerpo = restClient.post()
                    .uri("/buscar_normativa")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(peticion)
                    .retrieve()
                    .body(String.class);
            JsonNode raiz = objectMapper.readTree(cuerpo == null ? "{}" : cuerpo);
            if (!raiz.path("evidencia_suficiente").asBoolean(false)) {
                return Optional.empty();
            }
            List<Map<String, Object>> citas = new ArrayList<>();
            for (JsonNode f : raiz.path("fragmentos")) {
                String texto = f.path("texto").asString("").trim();
                if (texto.isEmpty()) {
                    continue;
                }
                Map<String, Object> cita = new LinkedHashMap<>();
                cita.put("fuente", nombreDocumento(f.path("documento").asString("")));
                cita.put("referencia", referenciaPaginas(f.path("pagina_desde"), f.path("pagina_hasta")));
                cita.put("fragmento", texto.length() > FRAGMENTO_MAX ? texto.substring(0, FRAGMENTO_MAX).trim() + "…" : texto);
                citas.add(cita);
                if (citas.size() >= limite) {
                    break;
                }
            }
            return citas.isEmpty() ? Optional.empty() : Optional.of(citas);
        } catch (RuntimeException e) {
            // 503 (RAG apagado o sin base), motor caído o respuesta rara: se usa la búsqueda por palabras.
            log.debug("RAG del motor no disponible, se usa la búsqueda por palabras: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Medidas que la normativa exige para un riesgo ({@code POST /plan_accion} del motor), como citas
     * {fuente, referencia, fragmento} donde el fragmento es la medida textual. Vacío si el RAG está
     * apagado, no responde o los documentos no traen medidas. Nunca lanza.
     */
    public Optional<List<Map<String, Object>>> planAccion(String consulta, int limite) {
        if (!habilitado || consulta == null || consulta.isBlank() || limite < 1) {
            return Optional.empty();
        }
        try {
            Map<String, Object> peticion = new LinkedHashMap<>();
            peticion.put("consulta", consulta.length() > 2000 ? consulta.substring(0, 2000) : consulta);
            peticion.put("limite", Math.min(limite, 10));
            String cuerpo = restClient.post()
                    .uri("/plan_accion")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(peticion)
                    .retrieve()
                    .body(String.class);
            JsonNode raiz = objectMapper.readTree(cuerpo == null ? "{}" : cuerpo);
            if (!raiz.path("evidencia_suficiente").asBoolean(false)) {
                return Optional.empty();
            }
            List<Map<String, Object>> medidas = new ArrayList<>();
            for (JsonNode m : raiz.path("medidas")) {
                String texto = m.path("medida").asString("").trim();
                if (texto.isEmpty()) {
                    continue;
                }
                Map<String, Object> cita = new LinkedHashMap<>();
                cita.put("fuente", nombreDocumento(m.path("documento").asString("")));
                cita.put("referencia", referenciaPaginas(m.path("pagina_desde"), m.path("pagina_hasta")));
                cita.put("fragmento", texto.length() > FRAGMENTO_MAX ? texto.substring(0, FRAGMENTO_MAX).trim() + "…" : texto);
                medidas.add(cita);
                if (medidas.size() >= limite) {
                    break;
                }
            }
            return medidas.isEmpty() ? Optional.empty() : Optional.of(medidas);
        } catch (RuntimeException e) {
            log.debug("Plan de acción del RAG no disponible: {}", e.getMessage());
            return Optional.empty();
        }
    }

    static String nombreDocumento(String archivo) {
        String n = archivo == null ? "" : archivo.trim();
        if (n.toLowerCase().endsWith(".pdf")) {
            n = n.substring(0, n.length() - 4);
        }
        return n.isEmpty() ? "documento sin nombre" : n;
    }

    static String referenciaPaginas(JsonNode desde, JsonNode hasta) {
        if (!desde.isNumber()) {
            return "página no indicada";
        }
        int d = desde.asInt();
        int h = hasta.isNumber() ? hasta.asInt() : d;
        return h > d ? "págs. " + d + "-" + h : "pág. " + d;
    }
}
