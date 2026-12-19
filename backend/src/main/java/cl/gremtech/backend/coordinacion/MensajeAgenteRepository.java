package cl.gremtech.backend.coordinacion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface MensajeAgenteRepository extends JpaRepository<MensajeAgenteEntity, String> {

    List<MensajeAgenteEntity> findAllByOrderByTsDescIdDesc();

    List<MensajeAgenteEntity> findByFechaOrderByTsDescIdDesc(LocalDate fecha);
}
