package com.ecut.agentops.repo;

import com.ecut.agentops.model.Alert;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AlertRepository extends JpaRepository<Alert, Long> {

    List<Alert> findByIncidentIdOrderByIdDesc(Long incidentId);

    long countByIncidentId(Long incidentId);
}
