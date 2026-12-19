package cl.gremtech.backend.trabajador;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TrabajadorRepository extends JpaRepository<TrabajadorEntity, String> {

    List<TrabajadorEntity> findByConsentimientoTrueOrderByIdAsc();
}
