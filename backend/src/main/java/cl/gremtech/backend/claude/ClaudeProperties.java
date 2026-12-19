package cl.gremtech.backend.claude;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración de Claude. La clave sale de `ANTHROPIC_API_KEY` (nunca del repo); sin clave, las funciones
 * que dependen de Claude responden "no disponible" en vez de inventar datos.
 */
@ConfigurationProperties(prefix = "gremtech.claude")
public class ClaudeProperties {

    /** Clave de la API. Vacía = Claude no disponible. */
    private String apiKey = "";

    /** Modelo para decidir y recomendar (y leer planos). */
    private String modeloRecomendacion = "claude-sonnet-5-5";

    /** Modelo barato para redactar textos y reportes. */
    private String modeloDesarrollo = "claude-haiku-5-5";

    /** Tiempo máximo por llamada, en segundos. */
    private int timeoutSegundos = 120;

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getModeloRecomendacion() {
        return modeloRecomendacion;
    }

    public void setModeloRecomendacion(String modeloRecomendacion) {
        this.modeloRecomendacion = modeloRecomendacion;
    }

    public String getModeloDesarrollo() {
        return modeloDesarrollo;
    }

    public void setModeloDesarrollo(String modeloDesarrollo) {
        this.modeloDesarrollo = modeloDesarrollo;
    }

    public int getTimeoutSegundos() {
        return timeoutSegundos;
    }

    public void setTimeoutSegundos(int timeoutSegundos) {
        this.timeoutSegundos = timeoutSegundos;
    }
}
