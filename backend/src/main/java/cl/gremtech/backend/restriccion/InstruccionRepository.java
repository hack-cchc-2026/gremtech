package cl.gremtech.backend.restriccion;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface InstruccionRepository extends JpaRepository<InstruccionEntity, String> {

    List<InstruccionEntity> findAllByOrderByEnviadaTsDesc();
}
