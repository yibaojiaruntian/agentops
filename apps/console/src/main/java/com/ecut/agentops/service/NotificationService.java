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
 * 已配置飞书 Webhook → 真实 POST（成功 sent / 失败 failed）；未配置 → 不发起请求，诚实落 mock。
 * Webhook 地址只在发送时从配置读取，不写入数据库、日志或响应。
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

    public NotificationService(NotificationMapper notificationMapper,
                               ProjectConfig projectConfig,
                               FeishuCardSender cardSender) {
        this.notificationMapper = notificationMapper;
        this.projectConfig = projectConfig;
        this.cardSender = cardSender;
    }

    /** 新事故（firing 告警）触发一次通知并落库；任何发送异常都不外抛。 */
    @Transactional
    public Notification notifyIncidentStarted(Incident incident, Alert alert) {
        FeishuCardBuilder.Card card = FeishuCardBuilder.build(
                incident, alert, projectConfig.frontendBaseUrl());
        Notification n = new Notification();
        n.setIncidentId(incident.getId());
        n.setTitle(card.title());
        n.setContent(card.text());
        n.setSentAt(LocalDateTime.now());

        String webhook = projectConfig.feishuWebhook();
        if (webhook == null || webhook.isBlank()) {
            n.setChannel(CHANNEL_MOCK);
            n.setReceiver(CHANNEL_MOCK);
            n.setStatus(STATUS_MOCK);
        } else {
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
        }
        notificationMapper.insert(n);
        return n;
    }

    @Transactional(readOnly = true)
    public List<Dto.NotificationView> list(Long incidentId) {
        List<Notification> rows = incidentId == null
                ? notificationMapper.selectAll()
                : notificationMapper.selectByIncidentId(incidentId);
        return rows.stream().map(Dto.NotificationView::of).toList();
    }
}
