package com.ecut.agentops.service;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.model.Severity;
import com.ecut.agentops.web.dto.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 在线告警接入不再依赖或触发本地取证。 */
class AlertServiceNoCaptureTest {

    private final IncidentMapper incidentMapper = Mockito.mock(IncidentMapper.class);
    private final AlertMapper alertMapper = Mockito.mock(AlertMapper.class);
    private final IncidentService incidentService = Mockito.mock(IncidentService.class);
    private final NotificationService notificationService = Mockito.mock(NotificationService.class);
    private AlertService alertService;
    private Incident incident;

    @BeforeEach
    void setUp() {
        alertService = new AlertService(incidentMapper, alertMapper, incidentService, notificationService);
        incident = new Incident();
        incident.setId(201L);
        incident.setTitle("HighCPU");
        incident.setServiceName("capture-check-service");
        incident.setSeverity(Severity.high);
        incident.setStatus(IncidentStatus.NEW);
        incident.setSource(IncidentSource.webhook);
        incident.setStartedAt(LocalDateTime.of(2026, 12, 25, 12, 0, 0));
        when(incidentMapper.selectByFingerprint(anyString(), anyLong())).thenReturn(List.of());
        when(incidentMapper.selectByServiceName(anyString(), anyLong())).thenReturn(List.of());
        when(incidentService.createOrReuse(anyLong(), anyString(), any(), any(), any(), anyString(),
                any(), anyString(), any())).thenReturn(incident);
        when(alertMapper.insert(any())).thenReturn(1);
        when(alertMapper.countByIncidentId(201L)).thenReturn(1L);
        when(alertMapper.selectByIncidentId(201L)).thenReturn(List.of());
    }

    @Test
    void newIncidentFiringIngestsWithoutLocalCaptureDependency() {
        var alert = new AlertPayloadParser.NormalizedAlert("alertmanager", "HighCPU",
                "capture-check-service", "high", "firing",
                LocalDateTime.of(2026, 12, 25, 12, 0, 0), "{}");
        Dto.AlertIngestView view = alertService.ingest(alert);
        assertEquals(201L, view.incidentId());
        verify(incidentService).createOrReuse(anyLong(), anyString(), any(), any(), any(), anyString(),
                any(), anyString(), any());
    }

    @Test
    void alertServiceHasNoRemoteCaptureField() {
        for (Field field : AlertService.class.getDeclaredFields()) {
            assertFalse(field.getName().toLowerCase().contains("capture"),
                    "AlertService 不应再持有取证依赖: " + field.getName());
        }
    }
}
