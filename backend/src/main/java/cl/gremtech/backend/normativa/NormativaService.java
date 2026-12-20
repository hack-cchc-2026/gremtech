package cl.gremtech.backend.normativa;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.multiempresa.MultiempresaProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Búsqueda mínima sobre la normativa compartida (esquema común, tabla normativa_rag): DS 594 y
 * Ley 16.744. Es la única información que comparten todas las empresas; no lleva datos de ninguna.
 * La búsqueda es por palabras (sin vectores): suficiente para citar el artículo correcto.
 */
@Service
public class NormativaService {

    private static final Logger log = LoggerFactory.getLogger(NormativaService.class);
    private static final int FRAGMENTO_MAX = 320;
    private static final Set<String> VACIAS = Set.of(
            "de", "la", "el", "los", "las", "del", "en", "y", "a", "que", "por", "con", "para", "una", "uno", "sin");

    public record Norma(String id, String norma, String articulo, String titulo, String contenido, String fuenteUrl) {
        /** Cita en el formato del contrato: fuente, referencia y fragmento. */
        public Map<String, Object> cita() {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("fuente", norma);
            c.put("referencia", articulo);
            String f = contenido == null ? "" : contenido.trim();
            c.put("fragmento", f.length() > FRAGMENTO_MAX ? f.substring(0, FRAGMENTO_MAX).trim() + "…" : f);
            return c;
        }
    }

    private final JdbcTemplate jdbc;
    private final String tabla;

    public NormativaService(JdbcTemplate jdbc, MultiempresaProperties propiedades) {
        this.jdbc = jdbc;
        String esquema = propiedades.getEsquemaComun();
        if (esquema == null || !ContratoConstantes.SCHEMA_NAME_PATTERN.matcher(esquema).matches()) {
            throw new IllegalStateException("Esquema común inválido para la normativa: " + esquema);
        }
        this.tabla = esquema + ".normativa_rag";
    }

    /** Las normas que mejor calzan con la consulta (vacío si ninguna comparte palabras). */
    public List<Norma> buscar(String consulta, int limite) {
        List<String> claves = palabras(consulta);
        if (claves.isEmpty() || limite < 1) {
            return List.of();
        }
        List<Norma> todas;
        try {
            todas = jdbc.query(
                    "SELECT id, norma, articulo, titulo, contenido, fuente_url FROM " + tabla,
                    (rs, i) -> new Norma(rs.getString("id"), rs.getString("norma"), rs.getString("articulo"),
                            rs.getString("titulo"), rs.getString("contenido"), rs.getString("fuente_url")));
        } catch (RuntimeException e) {
            log.warn("No se pudo leer la normativa: {}", e.getMessage());
            return List.of();
        }
        record Puntaje(Norma norma, int puntos) {
        }
        List<Puntaje> puntajes = new ArrayList<>();
        for (Norma n : todas) {
            String texto = normalizar(n.titulo() + " " + n.articulo() + " " + n.norma() + " " + n.contenido());
            int puntos = 0;
            for (String clave : claves) {
                if (texto.contains(clave)) {
                    puntos++;
                }
            }
            if (puntos > 0) {
                puntajes.add(new Puntaje(n, puntos));
            }
        }
        puntajes.sort(Comparator.comparingInt(Puntaje::puntos).reversed().thenComparing(p -> p.norma().id()));
        return puntajes.stream().limit(limite).map(Puntaje::norma).toList();
    }

    static List<String> palabras(String consulta) {
        if (consulta == null) {
            return List.of();
        }
        String corta = consulta.length() > 300 ? consulta.substring(0, 300) : consulta;
        List<String> out = new ArrayList<>();
        for (String p : normalizar(corta).split("[^a-z0-9]+")) {
            if (p.length() >= 4 && !VACIAS.contains(p) && !out.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }

    private static String normalizar(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }
}
