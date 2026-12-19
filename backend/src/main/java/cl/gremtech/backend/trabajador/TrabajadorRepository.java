package cl.gremtech.backend.trabajador;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface TrabajadorRepository extends JpaRepository<TrabajadorEntity, String> {

    @Query("select t.id from TrabajadorEntity t")
    List<String> findAllIds();

    List<TrabajadorEntity> findByConsentimientoTrueOrderByIdAsc();

    Optional<TrabajadorEntity> findByAliasIgnoreCase(String alias);

    boolean existsByAliasIgnoreCase(String alias);

    boolean existsByAliasIgnoreCaseAndIdNot(String alias, String id);

    long countByConsentimientoTrue();

    long countByConsentimientoTrueAndValidoHastaBefore(LocalDate hoy);

    long countByConsentimientoFalseAndRevocadoEnIsNotNull();
}
