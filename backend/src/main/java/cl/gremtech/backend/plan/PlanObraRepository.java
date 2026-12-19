package cl.gremtech.backend.plan;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface PlanObraRepository extends JpaRepository<PlanObraEntity, Long> {

    Optional<PlanObraEntity> findFirstByActivoTrueOrderByIdDesc();

    List<PlanObraEntity> findAllByOrderByIdDesc();

    List<PlanObraEntity> findByActivoTrue();

    @Query("select coalesce(max(p.version), 0) from PlanObraEntity p")
    int findMaxVersion();
}
