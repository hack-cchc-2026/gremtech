package cl.gremtech.backend.alerta;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AlertaAtencionHistorialRepository extends JpaRepository<AlertaAtencionHistorialEntity, Long> {

    List<AlertaAtencionHistorialEntity> findByAlertaIdOrderByTsAscIdAsc(String alertaId);

    long countByAccion(String accion);
}
