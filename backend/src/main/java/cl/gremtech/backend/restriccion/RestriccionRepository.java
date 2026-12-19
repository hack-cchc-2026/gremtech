package cl.gremtech.backend.restriccion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RestriccionRepository extends JpaRepository<RestriccionEntity, String> {

    List<RestriccionEntity> findByActivaTrueOrderByIdAsc();

    List<RestriccionEntity> findByActivaTrueAndZona(String zona);
}
