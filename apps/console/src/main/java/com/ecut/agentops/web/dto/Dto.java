package com.ecut.agentops.web.dto;

import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.DiagnosisTask;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.Notification;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/** 接口出参 DTO：时间统一格式化为 UTC+8 字符串。 */
public final class Dto {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Dto() {
    }

    public static String fmt(LocalDateTime t) {
        return t == null ? null : t.format(FMT);
    }

    public record IncidentView(
            Long id,
            String title,
            String severity,
            String urgency,
            String priority,
            String serviceName,
            String status,
            String source,
            String fingerprint,
            String incidentGroup,
            Long parentIncidentId,
            String summary,
            String rootCause,
            String nextSteps,
            String runbookLink,
            String startedAt,
            String resolvedAt,
            String reviewStatus,
            String reviewNote,
            String reviewer,
            String reviewedAt,
            String createdAt,
            String updatedAt
    ) {
        public static IncidentView of(Incident i) {
            return new IncidentView(
                    i.getId(), i.getTitle(),
                    i.getSeverity() == null ? null : i.getSeverity().name(),
                    i.getUrgency(), i.getPriority(), i.getServiceName(),
                    i.getStatus() == null ? null : i.getStatus().name(),
                    i.getSource() == null ? null : i.getSource().name(),
                    i.getFingerprint(), i.getIncidentGroup(), i.getParentIncidentId(),
                    i.getSummary(), i.getRootCause(), i.getNextSteps(),
                    i.getRunbookLink(), fmt(i.getStartedAt()), fmt(i.getResolvedAt()),
                    i.getReviewStatus(), i.getReviewNote(), i.getReviewer(), fmt(i.getReviewedAt()),
                    fmt(i.getCreatedAt()), fmt(i.getUpdatedAt()));
        }
    }

    public record AlertView(
            Long id,
            Long incidentId,
            String source,
            String alertName,
            String rawPayload,
            String status,
            String receivedAt,
            String resolvedAt,
            String fingerprint
    ) {
        public static AlertView of(Alert a) {
            return new AlertView(
                    a.getId(), a.getIncidentId(), a.getSource(), a.getAlertName(), a.getRawPayload(),
                    a.getStatus() == null ? null : a.getStatus().name(),
                    fmt(a.getReceivedAt()), fmt(a.getResolvedAt()), a.getFingerprint());
        }
    }

    public record TaskView(
            Long id,
            Long incidentId,
            String method,
            String status,
            String externalRef,
            String error,
            String createdAt,
            String updatedAt
    ) {
        public static TaskView of(DiagnosisTask t) {
            return new TaskView(
                    t.getId(), t.getIncidentId(),
                    t.getMethod() == null ? null : t.getMethod().name(),
                    t.getStatus() == null ? null : t.getStatus().name(),
                    t.getExternalRef(), t.getError(),
                    fmt(t.getCreatedAt()), fmt(t.getUpdatedAt()));
        }
    }

    /** 事故列表：总数 + 按状态分组。 */
    public record IncidentListView(long total, Map<String, List<IncidentView>> groups) {
    }

    /** 事故详情：事故 + 其告警列表。 */
    public record IncidentDetailView(IncidentView incident, List<AlertView> alerts) {
    }

    /** 事故组视图：根因事故在前，症状事故在后；未成组时 groupId 为 null。 */
    public record IncidentGroupView(String groupId, Long rootIncidentId, List<IncidentView> incidents) {
    }

    /** 告警接入受理结果。 */
    public record AlertIngestView(Long incidentId, IncidentView incident, long alertCount, boolean merged) {
    }

    /** 通知记录视图。 */
    public record NotificationView(
            Long id,
            Long incidentId,
            String channel,
            String receiver,
            String title,
            String content,
            String status,
            String sentAt
    ) {
        public static NotificationView of(Notification n) {
            return new NotificationView(
                    n.getId(), n.getIncidentId(), n.getChannel(), n.getReceiver(), n.getTitle(),
                    n.getContent(), n.getStatus(), fmt(n.getSentAt()));
        }
    }
}
