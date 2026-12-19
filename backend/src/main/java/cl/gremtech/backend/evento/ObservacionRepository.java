package cl.gremtech.backend.evento;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ObservacionRepository extends JpaRepository<ObservacionEntity, Long> {

    List<ObservacionEntity> findTop50ByOrderByTsDesc();

    List<ObservacionEntity> findTop50ByZonaOrderByTsDesc(String zona);

    Optional<ObservacionEntity> findFirstByZonaOrderByTsDesc(String zona);

    List<ObservacionEntity> findByFechaAndHoraOrderByTsDesc(LocalDate fecha, Integer hora);
}
