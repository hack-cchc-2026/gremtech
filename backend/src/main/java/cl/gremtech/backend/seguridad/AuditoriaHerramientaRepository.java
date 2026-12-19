package cl.gremtech.backend.seguridad;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditoriaHerramientaRepository extends JpaRepository<AuditoriaHerramientaEntity, Long> {

    List<AuditoriaHerramientaEntity> findAllByOrderByTsDescIdDesc();
}
