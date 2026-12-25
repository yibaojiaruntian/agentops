package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.mapper.DiagnosisStepMapper;
import com.ecut.agentops.mapper.DiagnosisTaskMapper;
import com.ecut.agentops.mapper.EvidenceMapper;
import com.ecut.agentops.model.DiagnosisMethod;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.web.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 症状事故不能单独提交诊断，诊断只在根因事故执行。 */
class DiagnosisSymptomGuardTest {

    private final IncidentService incidentService = Mockito.mock(IncidentService.class);
    private final DiagnosisTaskMapper taskMapper = Mockito.mock(DiagnosisTaskMapper.class);
    private final DiagnosisReportMapper reportMapper = Mockito.mock(DiagnosisReportMapper.class);
    private final DiagnosisStepMapper stepMapper = Mockito.mock(DiagnosisStepMapper.class);
    private final EvidenceMapper evidenceMapper = Mockito.mock(EvidenceMapper.class);
    private final AlertMapper alertMapper = Mockito.mock(AlertMapper.class);
    private final AgentClient agentClient = Mockito.mock(AgentClient.class);
    private final QuotaService quotaService = Mockito.mock(QuotaService.class);
    private DiagnosisRunService service;

    @BeforeEach
    void setUp() throws Exception {
        Path dir = Files.createTempDirectory("agentops-cfg-guard");
        Files.writeString(dir.resolve("project.template.json"),
                "{\"server\":{\"consoleBaseUrl\":\"http://localhost:8088\"}}");
        service = new DiagnosisRunService(incidentService, taskMapper, reportMapper, stepMapper,
                evidenceMapper, alertMapper, agentClient, new ProjectConfig(dir), quotaService);
    }

    @Test
    void symptomIncidentIsRejectedWithRootIncidentHint() {
        Incident symptom = new Incident();
        symptom.setId(501L);
        symptom.setServiceName("gateway-service");
        symptom.setStatus(IncidentStatus.NEW);
        symptom.setStartedAt(LocalDateTime.now());
        symptom.setIncidentGroup("GRP-500");
        symptom.setParentIncidentId(500L);
        Mockito.when(incidentService.require(501L)).thenReturn(symptom);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.submit(501L, DiagnosisMethod.agent));

        assertTrue(ex.getMessage().contains("症状事故"), ex.getMessage());
        assertTrue(ex.getMessage().contains("#500"), ex.getMessage());
        Mockito.verify(incidentService, Mockito.never()).createTask(Mockito.anyLong(), Mockito.any());
    }
}
