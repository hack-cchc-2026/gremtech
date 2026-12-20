package cl.gremtech.backend.plano;

import java.util.List;

/**
 * Lee un plano (PDF o imagen) y propone zonas. La implementación real usa Claude con visión;
 * las pruebas la reemplazan por una falsa. Nada de lo que devuelve entra al plan sin confirmación humana.
 */
public interface LectorPlano {

    boolean disponible();

    Lectura leer(Archivo archivo);

    enum Tipo {
        PDF("application/pdf"),
        PNG("image/png"),
        JPEG("image/jpeg");

        private final String mediaType;

        Tipo(String mediaType) {
            this.mediaType = mediaType;
        }

        public String mediaType() {
            return mediaType;
        }
    }

    record Archivo(byte[] bytes, Tipo tipo, String nombre) {
    }

    /** Zona tal como la propone el modelo, sin validar. */
    record ZonaLeida(
            String id,
            String nombre,
            Integer piso,
            Double superficieM2,
            Boolean exterior,
            Integer capacidadSugerida,
            String confianza
    ) {
    }

    record Lectura(
            boolean esPlanoDeObra,
            List<ZonaLeida> zonas,
            List<String> advertencias,
            String modelo,
            Double costoUsd
    ) {
    }

    /** Error al leer el plano, con el código y estado HTTP que verá quien llamó. */
    class LecturaPlanoException extends RuntimeException {
        private final int estado;
        private final String codigo;

        public LecturaPlanoException(int estado, String codigo, String mensaje, Throwable causa) {
            super(mensaje, causa);
            this.estado = estado;
            this.codigo = codigo;
        }

        public int estado() {
            return estado;
        }

        public String codigo() {
            return codigo;
        }
    }
}
