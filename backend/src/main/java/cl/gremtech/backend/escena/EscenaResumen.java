package cl.gremtech.backend.escena;

import java.time.OffsetDateTime;

/** Proyección para listar: no trae las imágenes (Hibernate solo lee estas columnas). */
public interface EscenaResumen {

    String getId();

    OffsetDateTime getTs();

    String getZona();

    Integer getHora();

    String getPeligrosJson();

    String getEstado();

    String getAlertaId();

    boolean isEsEjemplo();
}
