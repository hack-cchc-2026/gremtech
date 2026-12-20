package cl.gremtech.backend.alerta;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface AlertaRepository extends JpaRepository<AlertaEntity, String> {

    List<AlertaEntity> findTop50ByOrderByTsDesc();

    List<AlertaEntity> findTop50ByZonaOrderByTsDesc(String zona);

    long countByFalsoPositivoTrue();

    /** Ids de escena que ya usaron alertas: la secuencia de escenas no los repite aunque se hayan borrado. */
    @Query("select a.escenaId from AlertaEntity a where a.escenaId is not null")
    List<String> findEscenaIdsUsados();

    @Query("select a from AlertaEntity a where a.falsoPositivo = false and (a.estadoAtencion is null or a.estadoAtencion in ('pendiente', 'en_atencion')) order by a.ts asc")
    List<AlertaEntity> findAlertasAbiertasOrderByTsAsc();
}
