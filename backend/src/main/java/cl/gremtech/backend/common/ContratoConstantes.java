package cl.gremtech.backend.common;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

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

    public static final Set<String> FUENTES_EVENTO = Set.of("webcam", "video", "fija");
    public static final Set<String> FUENTES_PELIGRO = Set.of("detector", "qr");
    public static final Set<String> FUENTES_AMBIENTE = Set.of("pronostico", "sensor", "manual");
    public static final Set<String> ORIGENES_RECOMENDACION = Set.of("boton", "horaria", "escalamiento");
    public static final Set<String> ESTADOS_ACUSE = Set.of("recibida", "cumplida", "no_aplica");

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
}
