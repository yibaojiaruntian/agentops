package com.ecut.agentops.service;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.AlertStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.model.Severity;
import com.ecut.agentops.web.dto.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 告警接入触发取证的单元测试：新建事故才取证，合并/恢复不取证，取证异常不阻断入库。 */
class AlertServiceCaptureTriggerTest {

    private final IncidentMapper incidentMapper = Mockito.mock(IncidentMapper.class);
    private final AlertMapper alertMapper = Mockito.mock(AlertMapper.class);
    private final IncidentService incidentService = Mockito.mock(IncidentService.class);
    private final NotificationService notificationService = Mockito.mock(NotificationService.class);
    private final RemoteCaptureService remoteCapture = Mockito.mock(RemoteCaptureService.class);
    private AlertService alertService;

    private Incident incident;

    @BeforeEach
    void setUp() {
        alertService = new AlertService(incidentMapper, alertMapper, incidentService,
                notificationService, remoteCapture);
        incident = new Incident();
        incident.setId(101L);
        incident.setTitle("HighCPU");
        incident.setServiceName("order-service");
        incident.setSeverity(Severity.high);
        incident.setStatus(IncidentStatus.NEW);
        incident.setSource(IncidentSource.webhook);
        incident.setStartedAt(LocalDateTime.of(2026, 12, 23, 21, 59, 0));
        when(incidentMapper.selectByFingerprint(anyString(), anyLong())).thenReturn(List.of());
        when(incidentMapper.selectByServiceName(anyString(), anyLong())).thenReturn(List.of());
        when(incidentService.createOrReuse(anyLong(), anyString(), any(), any(), any(), anyString(),
                any(), anyString(), any())).thenReturn(incident);
        when(alertMapper.insert(any())).thenReturn(1);
        when(alertMapper.countByIncidentId(101L)).thenReturn(1L);
        when(alertMapper.selectByIncidentId(101L)).thenReturn(List.of());
    }

    private AlertPayloadParser.NormalizedAlert alert(String status) {
        return new AlertPayloadParser.NormalizedAlert("alertmanager", "HighCPU", "order-service",
                "high", status, LocalDateTime.of(2026, 12, 23, 21, 59, 0), "{}");
    }

    @Test
    void newIncidentFiringTriggersCaptureOnce() {
        Dto.AlertIngestView view = alertService.ingest(alert("firing"));
        assertEquals(101L, view.incidentId());
        ArgumentCaptor<LocalDateTime> startedAt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(remoteCapture, times(1)).captureEventAsync(startedAt.capture(), any());
        assertEquals(incident.getStartedAt(), startedAt.getValue());
    }

    @Test
    void duplicateAlertDoesNotTriggerCapture() {
        when(incidentMapper.selectByFingerprint(anyString(), anyLong())).thenReturn(List.of(incident));
        when(alertMapper.countByIncidentId(101L)).thenReturn(2L);
        alertService.ingest(alert("firing"));
        verify(remoteCapture, never()).captureEventAsync(any(), any());
    }

    @Test
    void sameServiceMergedAlertDoesNotTriggerCapture() {
        when(incidentMapper.selectByServiceName(anyString(), anyLong())).thenReturn(List.of(incident));
        when(alertMapper.countByIncidentId(101L)).thenReturn(2L);
        alertService.ingest(alert("firing"));
        verify(remoteCapture, never()).captureEventAsync(any(), any());
    }

    @Test
    void resolvedAlertDoesNotTriggerCapture() {
        Dto.AlertIngestView view = alertService.ingest(alert("resolved"));
        assertEquals(null, view.incidentId());
        verify(remoteCapture, never()).captureEventAsync(any(), any());
        verify(incidentService, never()).createOrReuse(anyLong(), anyString(), any(), any(), any(),
                anyString(), any(), anyString(), any());
        verify(alertMapper, never()).insert(any());
    }

    @Test
    void captureFailureDoesNotBlockIngest() {
        Mockito.doThrow(new IllegalStateException("ssh down"))
                .when(remoteCapture).captureEventAsync(any(), any());
        assertDoesNotThrow(() -> alertService.ingest(alert("firing")));
        verify(alertMapper, times(1)).insert(any());
    }

    @Test
    void captureCallbackFailureIsOnlyLogged() {
        // 取证异步回调报告失败，不应抛到告警入库路径
        Mockito.doAnswer(inv -> {
            Consumer<RemoteCaptureService.Result> cb = inv.getArgument(1);
            cb.accept(new RemoteCaptureService.Result(null, "/opt/data/x", "remote capture failed"));
            return null;
        }).when(remoteCapture).captureEventAsync(any(), any());
        assertDoesNotThrow(() -> alertService.ingest(alert("firing")));
    }
}
