package com.ecut.agentops.mapper;

import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertClusterRow;
import com.ecut.agentops.model.AlertStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AlertMapper {

    int insert(Alert alert);

    List<Alert> selectByIncidentId(@Param("incidentId") Long incidentId);

    long countByIncidentId(@Param("incidentId") Long incidentId);

    int markResolved(@Param("id") Long id,
                     @Param("status") AlertStatus status,
                     @Param("resolvedAt") LocalDateTime resolvedAt);

    long count();

    /** 按组织与接收时间窗口取同簇告警（含所属事故的服务名）。 */
    List<AlertClusterRow> selectCluster(@Param("orgId") Long orgId,
                                        @Param("from") LocalDateTime from,
                                        @Param("to") LocalDateTime to);
}
