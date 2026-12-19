package cl.gremtech.backend.escena;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public interface EscenaRepository extends JpaRepository<EscenaEntity, String> {

    List<EscenaResumen> findAllByOrderByTsDesc();

    List<EscenaResumen> findByFechaOrderByTsDesc(LocalDate fecha);

    /** Solo los ids, para iniciar la secuencia sin cargar las imágenes. */
    @Query("select e.id from EscenaEntity e")
    List<String> findTodosLosIds();

    @Modifying
    @Transactional
    @Query("delete from EscenaEntity e where e.ts < :limite")
    int borrarAnterioresA(@Param("limite") OffsetDateTime limite);
}
