package cl.gremtech.backend.claude;

import com.anthropic.errors.AnthropicException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Pide a Claude que redacte un texto corto a partir de datos que ya calculó el sistema.
 *
 * <p>Nunca inventa: devuelve vacío (y el llamador usa su plantilla) si no hay clave, si el
 * presupuesto bajó de la reserva, si Claude falla o se niega, o si el texto trae una cifra que no
 * estaba en los datos. Así las cifras siempre salen del motor.
 */
@Component
public class RedactorClaude {

    private static final Logger log = LoggerFactory.getLogger(RedactorClaude.class);
    private static final Pattern NUMERO = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static final int LARGO_MAX = 900;

    public record Redaccion(String texto, String modelo, Double costoUsd) {
    }

    private final ClaudeCliente claude;

    public RedactorClaude(ClaudeCliente claude) {
        this.claude = claude;
    }

    public boolean disponible() {
        return claude.disponible() && claude.presupuestoPermite();
    }

    /**
     * @param modelo      modelo a usar (sonnet para recomendar, haiku para textos y reportes)
     * @param sistema     instrucciones fijas; nunca lleva texto externo
     * @param datosFuente datos ya calculados (texto externo va dentro de etiquetas dato_no_confiable)
     */
    public Optional<Redaccion> redactar(String modelo, String sistema, String datosFuente, long maxTokens) {
        if (!disponible()) {
            return Optional.empty();
        }
        MessageCreateParams params = MessageCreateParams.builder()
                .model(modelo)
                .maxTokens(maxTokens)
                .system(sistema)
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .addUserMessage(datosFuente)
                .build();
        BetaMessage respuesta;
        try {
            respuesta = claude.cliente().beta().messages().create(params);
        } catch (AnthropicException | IllegalStateException e) {
            log.warn("Claude no pudo redactar el texto: {}", e.getMessage());
            return Optional.empty();
        }

        String modeloReal = respuesta.model().asString();
        Double costo = ClaudeCliente.costoUsd(modeloReal,
                respuesta.usage().inputTokens(), respuesta.usage().outputTokens());
        claude.registrarGasto(costo);

        Optional<BetaStopReason> fin = respuesta.stopReason();
        if (fin.isPresent() && (fin.get().equals(BetaStopReason.REFUSAL)
                || fin.get().equals(BetaStopReason.MAX_TOKENS))) {
            log.warn("Claude no entregó un texto usable (motivo de término: {})", fin.get());
            return Optional.empty();
        }
        String texto = respuesta.content().stream()
                .flatMap(b -> b.text().stream())
                .map(t -> t.text())
                .collect(Collectors.joining())
                .trim();
        if (texto.isEmpty() || texto.length() > LARGO_MAX) {
            log.warn("Claude devolvió un texto vacío o demasiado largo ({} caracteres)", texto.length());
            return Optional.empty();
        }
        Set<String> inventadas = numerosInventados(texto, datosFuente);
        if (!inventadas.isEmpty()) {
            log.warn("Se descartó el texto de Claude: trae cifras que no estaban en los datos {}", inventadas);
            return Optional.empty();
        }
        return Optional.of(new Redaccion(texto, modeloReal, costo));
    }

    /** Cifras del texto que no aparecen en los datos de origen (vacío si todas vienen de ellos). */
    public static Set<String> numerosInventados(String texto, String datosFuente) {
        Set<String> permitidos = numeros(datosFuente);
        Set<String> sobran = new HashSet<>(numeros(texto));
        sobran.removeAll(permitidos);
        return sobran;
    }

    private static Set<String> numeros(String texto) {
        Set<String> out = new HashSet<>();
        if (texto == null) {
            return out;
        }
        Matcher m = NUMERO.matcher(texto.toLowerCase(Locale.ROOT));
        while (m.find()) {
            out.add(m.group().replace(',', '.'));
        }
        return out;
    }
}
