package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.NotificationMapper;
import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.Notification;
import com.ecut.agentops.web.dto.Dto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 通知服务：新事故触发 Investigation Started 通知卡片。
 * 渠道优先级：飞书自建应用（凭证 + chatId 齐全）→ 飞书 Webhook → mock。
 * 成功记 sent、失败记 failed；未配置任何渠道时不发起请求，诚实落 mock。
 * Webhook 地址、应用密钥与 tenant_access_token 只在发送时使用，不写入数据库、日志或响应。
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    public static final String CHANNEL_FEISHU = "feishu";
    public static final String CHANNEL_MOCK = "mock";
    public static final String STATUS_SENT = "sent";
    public static final String STATUS_FAILED = "failed";
    public static final String STATUS_MOCK = "mock";

    private final NotificationMapper notificationMapper;
    private final ProjectConfig projectConfig;
    private final FeishuCardSender cardSender;
    private final FeishuAppCardSender appCardSender;

    public NotificationService(NotificationMapper notificationMapper,
                               ProjectConfig projectConfig,
                               FeishuCardSender cardSender,
                               FeishuAppCardSender appCardSender) {
        this.notificationMapper = notificationMapper;
        this.projectConfig = projectConfig;
        this.cardSender = cardSender;
        this.appCardSender = appCardSender;
    }

    /** 新事故（firing 告警）触发一次通知并落库；任何发送异常都不外抛。 */
    @Transactional
    public Notification notifyIncidentStarted(Incident incident, Alert alert) {
        String appId = projectConfig.feishuAppId();
        String appSecret = projectConfig.feishuAppSecret();
        String chatId = projectConfig.feishuChatId();
        boolean appConfigured = notBlank(appId) && notBlank(appSecret) && notBlank(chatId);

        java.util.List<String> mentions = appConfigured
                ? projectConfig.feishuMentionOpenIds(incident.getServiceName())
                : java.util.List.of();
        FeishuCardBuilder.Card card = FeishuCardBuilder.build(
                incident, alert, projectConfig.frontendBaseUrl(), mentions);
        Notification n = new Notification();
        n.setIncidentId(incident.getId());
        n.setTitle(card.title());
        n.setContent(card.text());
        n.setSentAt(LocalDateTime.now());

        String webhook = projectConfig.feishuWebhook();
        if (appConfigured) {
            n.setChannel(CHANNEL_FEISHU);
            n.setReceiver("feishu-chat:" + chatId);
            try {
                FeishuAppCardSender.SendResult result =
                        appCardSender.sendCard(appId, appSecret, chatId, card.card());
                n.setStatus(result.ok() ? STATUS_SENT : STATUS_FAILED);
                if (!result.ok()) {
                    log.warn("飞书自建应用通知发送失败: incidentId={}, detail={}", incident.getId(), result.detail());
                }
            } catch (Exception e) {
                n.setStatus(STATUS_FAILED);
                log.warn("飞书自建应用通知发送异常: incidentId={}, error={}",
                        incident.getId(), e.getClass().getSimpleName());
            }
        } else if (notBlank(webhook)) {
            n.setChannel(CHANNEL_FEISHU);
            n.setReceiver("feishu-webhook");
            try {
                FeishuCardSender.SendResult result = cardSender.send(webhook, card.payload());
                n.setStatus(result.ok() ? STATUS_SENT : STATUS_FAILED);
                if (!result.ok()) {
                    log.warn("飞书通知发送失败: incidentId={}, detail={}", incident.getId(), result.detail());
                }
            } catch (Exception e) {
                n.setStatus(STATUS_FAILED);
                log.warn("飞书通知发送异常: incidentId={}, error={}", incident.getId(), e.getClass().getSimpleName());
            }
        } else {
            n.setChannel(CHANNEL_MOCK);
            n.setReceiver(CHANNEL_MOCK);
            n.setStatus(STATUS_MOCK);
        }
        notificationMapper.insert(n);
        return n;
    }

    private static boolean notBlank(String v) {
        return v != null && !v.isBlank();
    }

    @Transactional(readOnly = true)
    public List<Dto.NotificationView> list(Long incidentId) {
        Long orgId = com.ecut.agentops.auth.AuthContext.orgId();
        List<Notification> rows = incidentId == null
                ? notificationMapper.selectAllByOrg(orgId)
                : notificationMapper.selectByIncidentIdAndOrg(incidentId, orgId);
        return rows.stream().map(Dto.NotificationView::of).toList();
    }
}
