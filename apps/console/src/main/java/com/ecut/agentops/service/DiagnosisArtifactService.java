package com.ecut.agentops.service;

import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.mapper.DiagnosisStepMapper;
import com.ecut.agentops.mapper.EvidenceMapper;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.DiagnosisStep;
import com.ecut.agentops.model.Evidence;
import com.ecut.agentops.model.Incident;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 诊断产物服务：报告、步骤、证据的读取与装配。
 *
 * <p>报告落库时把证据数组、排除项数组、未获取项数组分列存储；查询时再装配回结构化形态。
 */
@Service
public class DiagnosisArtifactService {

    /** 证据条目视图（编号在装配时生成：E01 支持 / X1 排除 / N1 未获取）。 */
    public record EvidenceView(String id, String evidenceType, String source, String locator,
                                String observation, String supports) {
    }

    /** 排除项视图。 */
    public record RuledOutView(String id, String item, String basis) {
    }

    /** 未获取项视图。 */
    public record NotObtainedView(String id, String item) {
    }

    /** 报告视图。 */
    public record ReportView(Long id, Long incidentId, String method, String verdict, String confidence,
                             String rootCauseService, String faultType, String explanation, String nextSteps,
                             String model, Double cost, Long durationMs, String sourceNote, String createdAt,
                             List<EvidenceView> evidence, List<RuledOutView> ruledOut,
                             List<String> notObtained) {
    }

    /** 步骤视图。 */
    public record StepView(Long id, Integer round, String title, String tool, String summary,
                           String evidenceRefs, String createdAt) {
    }

    private final DiagnosisReportMapper reportMapper;
    private final DiagnosisStepMapper stepMapper;
    private final EvidenceMapper evidenceMapper;
    private final IncidentService incidentService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DiagnosisArtifactService(DiagnosisReportMapper reportMapper,
                                    DiagnosisStepMapper stepMapper,
                                    EvidenceMapper evidenceMapper,
                                    IncidentService incidentService) {
        this.reportMapper = reportMapper;
        this.stepMapper = stepMapper;
        this.evidenceMapper = evidenceMapper;
        this.incidentService = incidentService;
    }

    /** 事故必须存在，否则 404。 */
    @Transactional(readOnly = true)
    public Incident requireIncident(Long incidentId) {
        return incidentService.require(incidentId);
    }

    /** 最新一份报告；无报告时返回 null。 */
    @Transactional(readOnly = true)
    public ReportView latestReport(Long incidentId) {
        requireIncident(incidentId);
        DiagnosisReport report = reportMapper.selectLatestByIncident(incidentId);
        return report == null ? null : toView(report);
    }

    /** 全部报告（按创建时间倒序）。 */
    @Transactional(readOnly = true)
    public List<ReportView> reports(Long incidentId) {
        requireIncident(incidentId);
        List<ReportView> out = new ArrayList<>();
        for (DiagnosisReport report : reportMapper.selectByIncident(incidentId)) {
            out.add(toView(report));
        }
        return out;
    }

    /** 调查步骤，按轮次升序。 */
    @Transactional(readOnly = true)
    public List<StepView> steps(Long incidentId) {
        requireIncident(incidentId);
        List<StepView> out = new ArrayList<>();
        for (DiagnosisStep step : stepMapper.selectByIncident(incidentId)) {
            out.add(new StepView(step.getId(), step.getRound(), step.getTitle(), step.getTool(),
                    step.getSummary(), step.getEvidenceRefs(),
                    com.ecut.agentops.web.dto.Dto.fmt(step.getCreatedAt())));
        }
        return out;
    }

    /**
     * 证据账本：扁平的证据条目列表，每条带立场（support / rule_out / not_obtained）。
     *
     * <p>编号规则：支持性证据 E01、排除项 X1、未获取项 N1。
     * 排除项与未获取项优先取报告中写入的完整内容（诊断引擎的原始结论）。
     */
    @Transactional(readOnly = true)
    public List<EvidenceView> ledger(Long incidentId) {
        requireIncident(incidentId);
        List<EvidenceView> support = new ArrayList<>();
        List<RuledOutView> ruledOut = new ArrayList<>();
        List<NotObtainedView> notObtained = new ArrayList<>();
        for (Evidence e : evidenceMapper.selectByIncident(incidentId)) {
            if ("rule_out".equals(e.getSupports())) {
                ruledOut.add(new RuledOutView("X" + (ruledOut.size() + 1),
                        e.getLocator(), e.getObservation()));
            } else {
                support.add(new EvidenceView("E" + String.format("%02d", support.size() + 1),
                        e.getEvidenceType(), e.getSource(), e.getLocator(),
                        e.getObservation(), e.getSupports()));
            }
        }
        // 排除项与未获取项优先取报告中的 JSON 数组（诊断引擎写入的完整内容）
        DiagnosisReport report = reportMapper.selectLatestByIncident(incidentId);
        if (report != null) {
            // 证据表为空时回退到报告里的证据数组（诊断引擎可能只写了报告未拆表）
            if (support.isEmpty()) {
                int i = 1;
                for (Map<String, String> m : readList(report.getEvidenceJson())) {
                    support.add(new EvidenceView("E" + String.format("%02d", i++),
                            m.getOrDefault("evidenceType", ""), m.getOrDefault("source", ""),
                            m.getOrDefault("locator", ""), m.getOrDefault("observation", ""),
                            m.getOrDefault("supports", "support")));
                }
            }
            List<Map<String, String>> ruledOutJson = readList(report.getRuledOutJson());
            if (!ruledOutJson.isEmpty()) {
                ruledOut.clear();
                int i = 1;
                for (Map<String, String> m : ruledOutJson) {
                    ruledOut.add(new RuledOutView("X" + i++, m.getOrDefault("item", ""),
                            m.getOrDefault("basis", "")));
                }
            }
            List<String> notObtainedJson = readStringList(report.getNotObtainedJson());
            if (!notObtainedJson.isEmpty()) {
                notObtained.clear();
                int i = 1;
                for (String s : notObtainedJson) {
                    notObtained.add(new NotObtainedView("N" + i++, s));
                }
            }
        }
        List<EvidenceView> out = new ArrayList<>(support);
        for (RuledOutView r : ruledOut) {
            out.add(new EvidenceView(r.id(), "exclusion", "ruled_out", r.item(), r.basis(), "rule_out"));
        }
        for (NotObtainedView n : notObtained) {
            out.add(new EvidenceView(n.id(), "not_obtained", "not_obtained", "—", n.item(), "not_obtained"));
        }
        return out;
    }

    private ReportView toView(DiagnosisReport report) {
        List<EvidenceView> evidence = new ArrayList<>();
        List<Map<String, String>> parsed = readList(report.getEvidenceJson());
        int i = 1;
        for (Map<String, String> m : parsed) {
            evidence.add(new EvidenceView("E" + String.format("%02d", i++),
                    m.getOrDefault("evidenceType", ""), m.getOrDefault("source", ""),
                    m.getOrDefault("locator", ""), m.getOrDefault("observation", ""),
                    m.getOrDefault("supports", "support")));
        }
        List<RuledOutView> ruledOut = new ArrayList<>();
        int x = 1;
        for (Map<String, String> m : readList(report.getRuledOutJson())) {
            ruledOut.add(new RuledOutView("X" + x++, m.getOrDefault("item", ""),
                    m.getOrDefault("basis", "")));
        }
        List<String> notObtained = readStringList(report.getNotObtainedJson());
        return new ReportView(report.getId(), report.getIncidentId(), report.getMethod(),
                report.getVerdict(), report.getConfidence(), report.getRootCauseService(),
                report.getFaultType(), report.getExplanation(), report.getNextSteps(),
                report.getModel(), report.getCost() == null ? null : report.getCost().doubleValue(),
                report.getDurationMs(), report.getSourceNote(),
                com.ecut.agentops.web.dto.Dto.fmt(report.getCreatedAt()),
                evidence, ruledOut, notObtained);
    }

    private List<Map<String, String>> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, String>>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<String> readStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }
}
