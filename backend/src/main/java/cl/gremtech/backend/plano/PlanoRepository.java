package cl.gremtech.backend.plano;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PlanoRepository extends JpaRepository<PlanoEntity, String> {

    List<PlanoEntity> findAllByOrderByCreadoEnDesc();
}
