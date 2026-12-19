package cl.gremtech.backend.common;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class ContratoConstantes {

    private ContratoConstantes() {
    }

    public static final Set<String> ROLES_VALIDOS = Set.of(
            "constructor",
            "soldador",
            "operador_maquinaria",
            "ingeniero",
            "prevencionista",
            "supervisor"
    );

    public static final Set<String> PELIGROS_V1_1 = Set.of(
            "escalera",
            "silla",
            "material_desordenado",
            "PELIGRO:CARGA",
            "PELIGRO:CAIDA",
            "PELIGRO:DESORDEN"
    );

    public static final Set<String> PELIGROS_COMPAT_DOCX = Set.of(
            "PELIGRO:ZANJA",
            "MAQ:EXCAVADORA"
    );

    public static final Set<String> PELIGROS_VALIDOS;

    static {
        Set<String> union = new LinkedHashSet<>(PELIGROS_V1_1);
        union.addAll(PELIGROS_COMPAT_DOCX);
        PELIGROS_VALIDOS = Collections.unmodifiableSet(union);
    }

    public static final Set<String> FUENTES_EVENTO = Set.of("webcam", "video", "fija", "area");
    public static final Set<String> FUENTES_PELIGRO = Set.of("detector", "qr");
    public static final Set<String> FUENTES_AMBIENTE = Set.of("pronostico", "sensor", "manual");
    public static final Set<String> ORIGENES_RECOMENDACION = Set.of("boton", "horaria", "escalamiento", "agente_area");
    public static final Set<String> ESTADOS_ACUSE = Set.of("recibida", "cumplida", "no_aplica");

    public static final Set<String> PRENDAS_EPP = Set.of("casco", "chaleco", "guantes", "lentes", "calzado");
    public static final Set<String> PRIORIDADES_INSPECCION = Set.of("alta", "media", "baja");
    public static final Set<String> ACTORES_AGENTE = Set.of("area", "terreno", "persona");
    public static final Set<String> ACCIONES_AGENTE = Set.of(
            "observa",
            "pide_inspeccion",
            "acusa",
            "hallazgo",
            "recomienda",
            "aprobada",
            "rechazada"
    );

    public static final String HEADER_EMPRESA = "X-Empresa";
    public static final Pattern SCHEMA_NAME_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{1,40}$");
    public static final Pattern EMPRESA_ID_PATTERN = Pattern.compile("^EMP-\\d{2,}$");

    public static final String QR_PREFIJO_TRABAJADOR = "TRAB:";
    public static final String QR_PREFIJO_ZONA = "ZONA:";

    public static final Pattern TRABAJADOR_ID_PATTERN = Pattern.compile("^W-\\d{3,}$");
    public static final Pattern QR_TRABAJADOR_PATTERN = Pattern.compile("^TRAB:(W-\\d{3,})$");
    public static final Pattern QR_ZONA_PATTERN = Pattern.compile("^ZONA:(Z-[A-Z0-9]+)$");
    public static final Pattern QR_PELIGRO_PATTERN = Pattern.compile("^(PELIGRO:[A-Z_]+|MAQ:[A-Z_]+)$");
    public static final Pattern RUT_CHILENO_PATTERN = Pattern.compile("^\\d{1,2}\\.?\\d{3}\\.?\\d{3}-[\\dkK]$");
    public static final Pattern RUT_EMBEBIDO_PATTERN =
            Pattern.compile("(?<!\\d)\\d{1,2}\\.?\\d{3}\\.?\\d{3}-[\\dkK](?!\\w)");
    private static final Pattern ESPACIOS_REPETIDOS_PATTERN = Pattern.compile("\\s+");

    public static final ZoneOffset ZONA_CHILE = ZoneOffset.of("-03:00");
    public static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");

    public static String nowIso() {
        return OffsetDateTime.now(ZONA_CHILE).format(ISO_FORMATTER);
    }

    public static String formatIso(OffsetDateTime dateTime) {
        if (dateTime == null) {
            return null;
        }
        return dateTime.withOffsetSameInstant(ZONA_CHILE).format(ISO_FORMATTER);
    }

    public static String normalizarTrabajadorId(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.startsWith(QR_PREFIJO_TRABAJADOR)) {
            normalized = normalized.substring(QR_PREFIJO_TRABAJADOR.length()).trim();
        }
        return normalized.isEmpty() ? null : normalized;
    }

    public static String normalizarEspacios(String texto) {
        if (texto == null) {
            return null;
        }
        String colapsado = ESPACIOS_REPETIDOS_PATTERN.matcher(texto.trim()).replaceAll(" ");
        return colapsado.isEmpty() ? null : colapsado;
    }

    public static boolean contieneRutChileno(String texto) {
        if (texto == null || texto.isBlank()) {
            return false;
        }
        return RUT_EMBEBIDO_PATTERN.matcher(texto).find();
    }

    public static boolean consentimientoEfectivoVigente(boolean consentimiento, LocalDate validoHasta, LocalDate hoy) {
        if (!consentimiento) {
            return false;
        }
        if (validoHasta == null) {
            return true;
        }
        LocalDate referencia = hoy != null ? hoy : LocalDate.now(ZONA_CHILE);
        return !validoHasta.isBefore(referencia);
    }

    public static String estadoConsentimiento(boolean consentimiento, OffsetDateTime revocadoEn) {
        return estadoConsentimiento(consentimiento, revocadoEn, null, LocalDate.now(ZONA_CHILE));
    }

    public static String estadoConsentimiento(
            boolean consentimiento,
            OffsetDateTime revocadoEn,
            LocalDate validoHasta,
            LocalDate hoy
    ) {
        if (consentimiento) {
            LocalDate referencia = hoy != null ? hoy : LocalDate.now(ZONA_CHILE);
            if (validoHasta != null && validoHasta.isBefore(referencia)) {
                return "expirado";
            }
            return "vigente";
        }
        return revocadoEn != null ? "revocado" : "pendiente";
    }
}
