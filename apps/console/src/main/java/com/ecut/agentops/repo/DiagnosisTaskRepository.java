package com.ecut.agentops.repo;

import com.ecut.agentops.model.DiagnosisTask;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DiagnosisTaskRepository extends JpaRepository<DiagnosisTask, Long> {

    List<DiagnosisTask> findByIncidentIdOrderByIdDesc(Long incidentId);
}
