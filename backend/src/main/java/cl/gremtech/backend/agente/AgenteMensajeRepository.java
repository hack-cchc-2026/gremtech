package cl.gremtech.backend.agente;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AgenteMensajeRepository extends JpaRepository<AgenteMensajeEntity, String> {
    List<AgenteMensajeEntity> findAllByOrderByTsDesc(Pageable pageable);
    List<AgenteMensajeEntity> findAllByZonaOrderByTsDesc(String zona, Pageable pageable);
}
