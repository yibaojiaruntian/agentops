package com.ecut.agentops.mapper;

import com.ecut.agentops.model.Notification;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface NotificationMapper {

    int insert(Notification notification);

    List<Notification> selectAll();

    List<Notification> selectAllByOrg(@Param("orgId") Long orgId);

    List<Notification> selectByIncidentId(@Param("incidentId") Long incidentId);

    List<Notification> selectByIncidentIdAndOrg(@Param("incidentId") Long incidentId, @Param("orgId") Long orgId);

    long count();
}
