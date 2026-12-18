package com.ecut.agentops.repo;

import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface IncidentRepository extends JpaRepository<Incident, Long> {

    /** 同指纹的活动事故（未恢复且未终态）。 */
    @Query("select i from Incident i where i.fingerprint = :fingerprint and i.resolvedAt is null "
            + "and i.status not in (com.ecut.agentops.model.IncidentStatus.COMPLETED, "
            + "com.ecut.agentops.model.IncidentStatus.FAILED) order by i.id desc")
    List<Incident> findActiveByFingerprint(@Param("fingerprint") String fingerprint);

    /** 同服务的活动事故。 */
    @Query("select i from Incident i where i.serviceName = :serviceName and i.resolvedAt is null "
            + "and i.status not in (com.ecut.agentops.model.IncidentStatus.COMPLETED, "
            + "com.ecut.agentops.model.IncidentStatus.FAILED) order by i.id desc")
    List<Incident> findActiveByServiceName(@Param("serviceName") String serviceName);

    List<Incident> findByStatus(IncidentStatus status);

    List<Incident> findByServiceName(String serviceName);

    @Query("select i from Incident i where (:status is null or i.status = :status) "
            + "and (:serviceName is null or i.serviceName = :serviceName) order by i.startedAt desc, i.id desc")
    List<Incident> search(@Param("status") IncidentStatus status, @Param("serviceName") String serviceName);

    Optional<Incident> findFirstByFingerprintOrderByIdDesc(String fingerprint);

    long countByResolvedAtIsNull();
}
