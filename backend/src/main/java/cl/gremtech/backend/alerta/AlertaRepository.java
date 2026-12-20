package cl.gremtech.backend.alerta;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface AlertaRepository extends JpaRepository<AlertaEntity, String> {

    List<AlertaEntity> findTop50ByOrderByTsDesc();

    List<AlertaEntity> findTop50ByZonaOrderByTsDesc(String zona);

    long countByFalsoPositivoTrue();

    /** Todos los id: sirve para saber cuál fue la última alerta al pedir una inspección. */
    @Query("select a.id from AlertaEntity a")
    List<String> findAllIds();

    /** Ids de escena que ya usaron alertas: la secuencia de escenas no los repite aunque se hayan borrado. */
    @Query("select a.escenaId from AlertaEntity a where a.escenaId is not null")
    List<String> findEscenaIdsUsados();
}
