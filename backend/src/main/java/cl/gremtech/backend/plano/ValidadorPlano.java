package cl.gremtech.backend.plano;

import cl.gremtech.backend.common.ContratoConstantes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Valida lo que propone el modelo antes de mostrarlo. La respuesta de Claude se trata como dato no confiable:
 * ids con formato, textos cortos y sin caracteres de control, números en rango y, si algo no cuadra,
 * se corrige o se descarta con una advertencia. Nunca se completa un dato que el plano no trae.
 */
final class ValidadorPlano {

    static final Pattern ID_ZONA = Pattern.compile("^Z-[A-Z0-9]{1,6}$");
    static final int MAX_ZONAS = 50;
    static final int MAX_NOMBRE = 80;
    static final int MAX_ADVERTENCIA = 200;
    static final int MAX_ADVERTENCIAS = 10;
    static final Set<String> CONFIANZAS = Set.of("alta", "media", "baja");

    private ValidadorPlano() {
    }

    record Resultado(List<Map<String, Object>> zonas, List<String> advertencias) {
    }

    static Resultado validar(LectorPlano.Lectura lectura) {
        List<String> advertencias = new ArrayList<>();
        if (!lectura.esPlanoDeObra()) {
            advertencias.add("El archivo no parece un plano de obra: revise que sea el correcto");
        }
        List<Map<String, Object>> zonas = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        int generadas = 0;
        boolean sinCapacidad = false;
        List<LectorPlano.ZonaLeida> leidas = lectura.zonas() == null ? List.of() : lectura.zonas();
        if (leidas.size() > MAX_ZONAS) {
            advertencias.add("El plano propone " + leidas.size() + " zonas; se muestran las primeras " + MAX_ZONAS);
        }
        for (LectorPlano.ZonaLeida z : leidas.stream().limit(MAX_ZONAS).toList()) {
            String id = z.id() == null ? "" : z.id().trim().toUpperCase(Locale.ROOT);
            if (!ID_ZONA.matcher(id).matches()) {
                do {
                    generadas++;
                    id = "Z-P" + generadas;
                } while (ids.contains(id));
                advertencias.add("Una zona venía con un id inválido; se le asignó " + id);
            }
            if (!ids.add(id)) {
                advertencias.add("Zona " + id + " repetida: se dejó solo la primera");
                continue;
            }
            String nombre = limpiar(z.nombre(), MAX_NOMBRE);
            if (nombre.isEmpty()) {
                nombre = "Zona sin nombre";
                advertencias.add("La zona " + id + " no trae nombre");
            }
            if (ContratoConstantes.contieneRutChileno(nombre)) {
                nombre = "Zona sin nombre";
                advertencias.add("El nombre de la zona " + id + " parecía un RUT y se quitó");
            }
            Integer piso = enRango(z.piso(), -10, 200);
            Double superficie = z.superficieM2() != null && z.superficieM2() > 0 && z.superficieM2() <= 1_000_000
                    ? Math.round(z.superficieM2() * 10.0) / 10.0 : null;
            Integer capacidad = enRango(z.capacidadSugerida(), 1, 500);
            if (capacidad == null) {
                sinCapacidad = true;
            }
            String confianza = z.confianza() != null && CONFIANZAS.contains(z.confianza().toLowerCase(Locale.ROOT))
                    ? z.confianza().toLowerCase(Locale.ROOT) : "baja";

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("nombre", nombre);
            m.put("piso", piso);
            m.put("superficie_m2", superficie);
            m.put("exterior", z.exterior());
            m.put("capacidad_sugerida", capacidad);
            m.put("confianza", confianza);
            m.put("fuente", "plano");
            zonas.add(m);
        }
        if (sinCapacidad) {
            advertencias.add("La capacidad de personas no sale del plano: la completa la oficina técnica");
        }
        List<String> delModelo = lectura.advertencias() == null ? List.of() : lectura.advertencias();
        for (String a : delModelo.stream().limit(MAX_ADVERTENCIAS).toList()) {
            String limpia = limpiar(a, MAX_ADVERTENCIA);
            if (!limpia.isEmpty() && !advertencias.contains(limpia)) {
                advertencias.add(limpia);
            }
        }
        return new Resultado(zonas, advertencias);
    }

    /** Quita caracteres de control y marcas HTML, colapsa espacios y corta al largo máximo. */
    static String limpiar(String texto, int max) {
        if (texto == null) {
            return "";
        }
        String t = texto.replaceAll("[\\p{Cc}\\p{Cf}]", " ")
                .replaceAll("[<>]", "")
                .replaceAll("\\s+", " ")
                .trim();
        return t.length() > max ? t.substring(0, max).trim() : t;
    }

    private static Integer enRango(Integer v, int min, int max) {
        return v != null && v >= min && v <= max ? v : null;
    }
}
