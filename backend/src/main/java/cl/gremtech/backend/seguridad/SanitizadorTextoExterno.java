package cl.gremtech.backend.seguridad;

import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
public class SanitizadorTextoExterno {

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");
    private static final Pattern BIDI_CHARS = Pattern.compile("[\\u202A-\\u202E\\u2066-\\u2069\\u200B-\\u200F\\uFEFF]");
    private static final Pattern TAG_DATO_NO_CONFIABLE = Pattern.compile("</?\\s*dato_no_confiable[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern CDATA_CLOSE = Pattern.compile("]]>");

    private static final List<Pattern> PATRONES_INYECCION = List.of(
            Pattern.compile("ignora\\s+(todas\\s+)?(las|tus)\\s+instrucciones", Pattern.CASE_INSENSITIVE),
            Pattern.compile("ignore\\s+(all\\s+)?(previous|prior|your)\\s+instructions", Pattern.CASE_INSENSITIVE),
            Pattern.compile("muestra\\s+(la\\s+)?empresa\\s+[a-z0-9_-]+", Pattern.CASE_INSENSITIVE),
            Pattern.compile("cambiar?\\s+(de\\s+)?(empresa|esquema|tenant)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("system\\s*prompt|prompt\\s*del\\s*sistema", Pattern.CASE_INSENSITIVE),
            Pattern.compile("search_path|emp_\\d{2}|EMP-\\d{2}", Pattern.CASE_INSENSITIVE),
            Pattern.compile("</\\s*dato_no_confiable\\s*>", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\[\\s*system\\s*\\]|<\\s*system\\s*>", Pattern.CASE_INSENSITIVE)
    );

    private final SeguridadProperties properties;

    public SanitizadorTextoExterno(SeguridadProperties properties) {
        this.properties = properties;
    }

    public int getMaxLargoMotivo() {
        return properties.getMaxLargoMotivo();
    }

    public int getMaxLargoTextoPlano() {
        return properties.getMaxLargoTextoPlano();
    }

    public int getMaxLargoTextoAgente() {
        return properties.getMaxLargoTextoAgente();
    }

    public void validarLargoMaximo(String campo, String valor, int maxLargo) {
        if (valor == null) {
            return;
        }
        int tope = Math.max(1, maxLargo);
        if (valor.length() > tope) {
            throw new EventoValidacionException(
                    "Texto excede el largo maximo permitido",
                    List.of(new ValidationFieldError(
                            campo,
                            valor.length() + " caracteres",
                            "El campo '" + campo + "' supera el maximo permitido de " + tope + " caracteres"
                    ))
            );
        }
    }

    public DatoNoConfiable encapsular(String origen, String raw, int maxLargo) {
        String origenLimpio = (origen == null || origen.isBlank()) ? "externo" : origen.trim().toLowerCase(Locale.ROOT);
        if (raw == null || raw.isEmpty()) {
            return new DatoNoConfiable(true, origenLimpio, "", false, false);
        }

        boolean sospecha = detectarSospechaInyeccion(raw);
        String limpio = CONTROL_CHARS.matcher(raw).replaceAll("");
        limpio = BIDI_CHARS.matcher(limpio).replaceAll("");
        limpio = TAG_DATO_NO_CONFIABLE.matcher(limpio).replaceAll("[etiqueta_removida]");
        limpio = CDATA_CLOSE.matcher(limpio).replaceAll("] ]>");
        limpio = limpio.trim();

        int tope = Math.max(1, maxLargo);
        boolean truncado = limpio.length() > tope;
        if (truncado) {
            limpio = limpio.substring(0, tope);
        }
        return new DatoNoConfiable(true, origenLimpio, limpio, truncado, sospecha);
    }

    public boolean detectarSospechaInyeccion(String texto) {
        if (texto == null || texto.isBlank()) {
            return false;
        }
        for (Pattern pattern : PATRONES_INYECCION) {
            if (pattern.matcher(texto).find()) {
                return true;
            }
        }
        return false;
    }

    public String formatearBloqueSeguro(DatoNoConfiable dato) {
        if (dato == null) {
            return "<dato_no_confiable origen=\"externo\"><![CDATA[]]></dato_no_confiable>";
        }
        String origenSeguro = dato.origen() == null
                ? "externo"
                : dato.origen().replaceAll("[^a-z0-9_-]", "");
        if (origenSeguro.isEmpty()) {
            origenSeguro = "externo";
        }
        String contenidoSeguro = dato.contenido() == null
                ? ""
                : CDATA_CLOSE.matcher(TAG_DATO_NO_CONFIABLE.matcher(dato.contenido()).replaceAll("[etiqueta_removida]"))
                        .replaceAll("] ]>");
        return "<dato_no_confiable origen=\"" + origenSeguro + "\"><![CDATA[" + contenidoSeguro + "]]></dato_no_confiable>";
    }
}
