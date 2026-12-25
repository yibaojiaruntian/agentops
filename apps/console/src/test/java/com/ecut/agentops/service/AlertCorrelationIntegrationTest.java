package com.ecut.agentops.service;

import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.DiagnosisMethod;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.web.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 告警接入 + 静态拓扑轻量关联 + 症状事故禁止重复诊断的集成测试（H2）。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AlertCorrelationIntegrationTest {

    @Autowired
    private AlertService alertService;
    @Autowired
    private IncidentMapper incidentMapper;
    @Autowired
    private ManagedTopologyService topologyService;
    @Autowired
    private DiagnosisRunService diagnosisRunService;

    @BeforeEach
    void seedTopology() {
        topologyService.ensureSeed(1L);
    }

    private AlertPayloadParser.NormalizedAlert firing(String name, String service, LocalDateTime at) {
        return new AlertPayloadParser.NormalizedAlert("alertmanager", name, service, "high",
                "firing", at, "{}");
    }

    @Test
    void cascadeAlertsShareIncidentGroupAndOnlyRootCanBeDiagnosed() {
        LocalDateTime t0 = LocalDateTime.now().minusMinutes(2);
        var gatewayView = alertService.ingest(firing("ServiceP95LatencyHigh", "gateway-service", t0));
        var productView = alertService.ingest(firing("ServiceCpuHigh", "product-service", t0.plusSeconds(40)));

        Incident gateway = incidentMapper.selectById(gatewayView.incidentId());
        Incident product = incidentMapper.selectById(productView.incidentId());

        assertNotNull(gateway.getIncidentGroup());
        assertEquals(gateway.getIncidentGroup(), product.getIncidentGroup());
        assertTrue(product.getIncidentGroup().startsWith("GRP-"));
        assertNull(product.getParentIncidentId(), "下游根因事故是事故组根");
        assertEquals(product.getId(), gateway.getParentIncidentId(), "上游延迟事故挂到根因事故");
        List<Incident> group = incidentMapper.selectByGroup(1L, product.getIncidentGroup());
        assertEquals(2, group.size());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> diagnosisRunService.submit(gateway.getId(), DiagnosisMethod.agent));
        assertTrue(ex.getMessage().contains("症状事故"), ex.getMessage());
        assertTrue(ex.getMessage().contains(String.valueOf(product.getId())), ex.getMessage());
    }

    @Test
    void unrelatedServicesStayOutOfGroup() {
        LocalDateTime t0 = LocalDateTime.now().minusMinutes(2);
        var userView = alertService.ingest(firing("ServiceP95LatencyHigh", "user-service", t0));
        var notifyView = alertService.ingest(firing("ServiceP95LatencyHigh", "notify-service", t0.plusSeconds(30)));

        Incident user = incidentMapper.selectById(userView.incidentId());
        Incident notify = incidentMapper.selectById(notifyView.incidentId());
        assertNull(user.getIncidentGroup());
        assertNull(notify.getIncidentGroup());
        assertNull(user.getParentIncidentId());
        assertNull(notify.getParentIncidentId());
    }

    @Test
    void alertsSixMinutesApartStaySeparate() {
        LocalDateTime t0 = LocalDateTime.now().minusMinutes(10);
        var gatewayView = alertService.ingest(firing("ServiceP95LatencyHigh", "gateway-service", t0));
        var productView = alertService.ingest(firing("ServiceCpuHigh", "product-service", t0.plusMinutes(6)));

        Incident gateway = incidentMapper.selectById(gatewayView.incidentId());
        Incident product = incidentMapper.selectById(productView.incidentId());
        assertNull(gateway.getIncidentGroup());
        assertNull(product.getIncidentGroup());
    }

    @Test
    void groupViewReturnsRootFirstThenSymptoms() {
        LocalDateTime t0 = LocalDateTime.now().minusMinutes(2);
        var gatewayView = alertService.ingest(firing("ServiceP95LatencyHigh", "gateway-service", t0));
        var orderView = alertService.ingest(firing("ServiceAvgLatencyHigh", "order-service", t0.plusSeconds(10)));
        var productView = alertService.ingest(firing("ServiceCpuHigh", "product-service", t0.plusSeconds(20)));

        var group = diagnosisRunServiceGroupView(productView.incidentId());
        assertEquals(productView.incidentId(), group.rootIncidentId());
        assertEquals(3, group.incidents().size());
        assertEquals(productView.incidentId(), group.incidents().get(0).id());
        assertTrue(group.incidents().stream().anyMatch(v -> v.id().equals(gatewayView.incidentId())
                && v.parentIncidentId().equals(productView.incidentId())));
        assertTrue(group.incidents().stream().anyMatch(v -> v.id().equals(orderView.incidentId())
                && v.parentIncidentId().equals(productView.incidentId())));
    }

    // 通过注入的 IncidentService 间接验证（避免额外字段）
    @Autowired
    private IncidentService incidentService;

    private com.ecut.agentops.web.dto.Dto.IncidentGroupView diagnosisRunServiceGroupView(Long id) {
        return incidentService.groupView(id);
    }
}
