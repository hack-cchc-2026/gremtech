package cl.gremtech.backend.alerta;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AlertaRepository extends JpaRepository<AlertaEntity, String> {

    List<AlertaEntity> findTop50ByOrderByTsDesc();

    List<AlertaEntity> findTop50ByZonaOrderByTsDesc(String zona);

    long countByFalsoPositivoTrue();
}
