package cl.gremtech.backend.evento;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ObservacionRepository extends JpaRepository<ObservacionEntity, Long> {

    List<ObservacionEntity> findTop50ByOrderByTsDesc();

    List<ObservacionEntity> findTop50ByZonaOrderByTsDesc(String zona);

    Optional<ObservacionEntity> findFirstByZonaOrderByTsDesc(String zona);

    List<ObservacionEntity> findByFechaAndHoraOrderByTsDesc(LocalDate fecha, Integer hora);

    @Query("""
            SELECT o FROM ObservacionEntity o
            WHERE o.zona IS NOT NULL
              AND o.hora BETWEEN 8 AND 17
              AND NOT EXISTS (
                  SELECT 1 FROM ObservacionEntity o2
                  WHERE o2.zona = o.zona
                    AND o2.hora = o.hora
                    AND (o2.ts > o.ts OR (o2.ts = o.ts AND o2.id > o.id))
              )
            ORDER BY o.zona ASC, o.hora ASC
            """)
    List<ObservacionEntity> findUltimasPorZonaYHora();

    @Query("""
            SELECT o FROM ObservacionEntity o
            WHERE o.fecha = :fecha
              AND o.zona IS NOT NULL
              AND o.hora BETWEEN 8 AND 17
              AND NOT EXISTS (
                  SELECT 1 FROM ObservacionEntity o2
                  WHERE o2.fecha = :fecha
                    AND o2.zona = o.zona
                    AND o2.hora = o.hora
                    AND (o2.ts > o.ts OR (o2.ts = o.ts AND o2.id > o.id))
              )
            ORDER BY o.zona ASC, o.hora ASC
            """)
    List<ObservacionEntity> findUltimasPorZonaYHoraPorFecha(@Param("fecha") LocalDate fecha);
}
