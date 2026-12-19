package cl.gremtech.backend.trabajador;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ConsentimientoHistorialRepository extends JpaRepository<ConsentimientoHistorialEntity, Long> {

    List<ConsentimientoHistorialEntity> findByTrabajadorIdOrderByTsDescIdDesc(String trabajadorId);

    List<ConsentimientoHistorialEntity> findAllByOrderByTsDescIdDesc();
}
