package cl.gremtech.backend.recomendacion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RecomendacionRepository extends JpaRepository<RecomendacionEntity, String> {

    List<RecomendacionEntity> findAllByOrderByCreadaEnDesc();
}
