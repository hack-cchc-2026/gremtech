package cl.gremtech.backend.trabajador;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TrabajadorRepository extends JpaRepository<TrabajadorEntity, String> {

    List<TrabajadorEntity> findByConsentimientoTrueOrderByIdAsc();

    Optional<TrabajadorEntity> findByAliasIgnoreCase(String alias);

    boolean existsByAliasIgnoreCase(String alias);

    boolean existsByAliasIgnoreCaseAndIdNot(String alias, String id);

    long countByConsentimientoTrue();

    long countByConsentimientoFalseAndRevocadoEnIsNotNull();
}
