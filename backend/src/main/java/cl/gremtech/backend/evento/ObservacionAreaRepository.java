package cl.gremtech.backend.evento;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ObservacionAreaRepository extends JpaRepository<ObservacionAreaEntity, Long> {

    List<ObservacionAreaEntity> findTop50ByOrderByTsDesc();

    List<ObservacionAreaEntity> findTop50ByZonaOrderByTsDesc(String zona);

    @Query("""
            SELECT o FROM ObservacionAreaEntity o
            WHERE o.zona IS NOT NULL
              AND NOT EXISTS (
                  SELECT 1 FROM ObservacionAreaEntity o2
                  WHERE o2.zona = o.zona
                    AND (o2.ts > o.ts OR (o2.ts = o.ts AND o2.id > o.id))
              )
            ORDER BY o.zona ASC
            """)
    List<ObservacionAreaEntity> findUltimasPorZona();
}
