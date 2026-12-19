package cl.gremtech.backend.claude;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.DoubleAdder;

/**
 * Cliente de Claude compartido por el backend (planos y, más adelante, el agente de área).
 * Se crea solo si hay clave; {@link #disponible()} dice si se puede llamar.
 */
@Component
@EnableConfigurationProperties(ClaudeProperties.class)
public class ClaudeCliente {

    /** USD por millón de tokens (entrada, salida), tarifas públicas de Anthropic al 2026-11. */
    private static final Map<String, double[]> PRECIOS = Map.of(
            "claude-sonnet-5-5", new double[]{2.0, 10.0},
            "claude-sonnet-5", new double[]{2.0, 10.0},
            "claude-haiku-5-5", new double[]{0.10, 0.50},
            "claude-opus-5-5", new double[]{4.0, 20.0}
    );

    private final ClaudeProperties propiedades;
    private volatile AnthropicClient cliente;
    /** Gasto acumulado desde que arrancó el backend (no se guarda: al reiniciar parte de cero). */
    private final DoubleAdder gastado = new DoubleAdder();

    public ClaudeCliente(ClaudeProperties propiedades) {
        this.propiedades = propiedades;
    }

    public boolean disponible() {
        String clave = propiedades.getApiKey();
        return clave != null && !clave.isBlank();
    }

    public AnthropicClient cliente() {
        if (!disponible()) {
            throw new IllegalStateException("Claude no está configurado (falta ANTHROPIC_API_KEY)");
        }
        AnthropicClient c = cliente;
        if (c == null) {
            synchronized (this) {
                c = cliente;
                if (c == null) {
                    c = AnthropicOkHttpClient.builder()
                            .apiKey(propiedades.getApiKey())
                            .timeout(Duration.ofSeconds(propiedades.getTimeoutSegundos()))
                            .build();
                    cliente = c;
                }
            }
        }
        return c;
    }

    public void registrarGasto(Double usd) {
        if (usd != null && usd > 0) {
            gastado.add(usd);
        }
    }

    public double gastadoUsd() {
        return gastado.sum();
    }

    /** Falso cuando lo gastado deja menos que la reserva: desde ahí todo texto sale de plantilla. */
    public boolean presupuestoPermite() {
        return gastado.sum() < propiedades.getPresupuestoUsd() - propiedades.getReservaUsd();
    }

    public ClaudeProperties propiedades() {
        return propiedades;
    }

    /** Costo en USD de una llamada según el modelo que respondió; null si el modelo no está en la tabla. */
    public static Double costoUsd(String modelo, long tokensEntrada, long tokensSalida) {
        double[] p = modelo == null ? null : PRECIOS.get(modelo);
        if (p == null) {
            return null;
        }
        double usd = (tokensEntrada * p[0] + tokensSalida * p[1]) / 1_000_000.0;
        return Math.round(usd * 10_000.0) / 10_000.0;
    }
}
