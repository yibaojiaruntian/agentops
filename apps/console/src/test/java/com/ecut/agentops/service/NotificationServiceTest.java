package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.NotificationMapper;
import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.model.Notification;
import com.ecut.agentops.model.Severity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 通知服务单元测试：mock、自建应用、Webhook、发送失败与凭证不外泄。 */
class NotificationServiceTest {

    private NotificationMapper mapper;
    private ProjectConfig config;
    private FeishuCardSender sender;
    private FeishuAppCardSender appSender;
    private NotificationService service;

    private Incident incident() {
        Incident i = new Incident();
        i.setId(42L);
        i.setTitle("HighCPU");
        i.setSeverity(Severity.high);
        i.setServiceName("product-service");
        i.setStatus(IncidentStatus.INVESTIGATING);
        i.setStartedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return i;
    }

    private Alert alert() {
        Alert a = new Alert();
        a.setIncidentId(42L);
        a.setSource("alertmanager");
        a.setAlertName("HighCPU");
        a.setStatus(AlertStatus.firing);
        a.setReceivedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return a;
    }

    @BeforeEach
    void setUp() {
        mapper = Mockito.mock(NotificationMapper.class);
        config = Mockito.mock(ProjectConfig.class);
        sender = Mockito.mock(FeishuCardSender.class);
        appSender = Mockito.mock(FeishuAppCardSender.class);
        Mockito.when(config.frontendBaseUrl()).thenReturn("http://localhost:5173/");
        service = new NotificationService(mapper, config, sender, appSender);
    }

    private Notification captured() {
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        Mockito.verify(mapper).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    void unconfiguredWebhookRecordsMockWithoutSending() {
        Mockito.when(config.feishuWebhook()).thenReturn(null);

        service.notifyIncidentStarted(incident(), alert());

        Notification n = captured();
        assertEquals("mock", n.getChannel());
        assertEquals("mock", n.getReceiver());
        assertEquals("mock", n.getStatus());
        assertEquals("Investigation Started", n.getTitle());
        assertEquals(42L, n.getIncidentId());
        assertNotNull(n.getSentAt());
        assertTrue(n.getContent().contains("HighCPU"));
        assertTrue(n.getContent().contains("alertmanager"));
        assertTrue(n.getContent().contains("product-service"));
        Mockito.verifyNoInteractions(sender, appSender);
    }

    @Test
    @SuppressWarnings("unchecked")
    void configuredWebhookSendsCardAndMarksSent() {
        String webhook = "https://open.feishu.cn/open-apis/bot/v2/hook/secret-token-xyz";
        Mockito.when(config.feishuWebhook()).thenReturn(webhook);
        Mockito.when(sender.send(Mockito.eq(webhook), Mockito.anyMap()))
                .thenReturn(new FeishuCardSender.SendResult(true, "HTTP 200 code=0"));

        service.notifyIncidentStarted(incident(), alert());

        Notification n = captured();
        assertEquals("feishu", n.getChannel());
        assertEquals("feishu-webhook", n.getReceiver());
        assertEquals("sent", n.getStatus());
        // Webhook 地址不得出现在落库字段中
        assertFalse(n.getContent().contains("secret-token"));
        assertFalse(n.getReceiver().contains("secret-token"));
        Mockito.verifyNoInteractions(appSender);

        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        Mockito.verify(sender).send(Mockito.eq(webhook), payloadCaptor.capture());
        Map<String, Object> payload = payloadCaptor.getValue();
        assertEquals("interactive", payload.get("msg_type"));
        Map<String, Object> card = (Map<String, Object>) payload.get("card");
        Map<String, Object> header = (Map<String, Object>) card.get("header");
        Map<String, Object> headerTitle = (Map<String, Object>) header.get("title");
        assertEquals("Investigation Started", headerTitle.get("content"));
        List<Map<String, Object>> elements = (List<Map<String, Object>>) card.get("elements");
        assertEquals(2, elements.size());
        Map<String, Object> action = elements.get(1);
        List<Map<String, Object>> actions = (List<Map<String, Object>>) action.get("actions");
        assertEquals("http://localhost:5173/incidents/42", actions.get(0).get("url"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void configuredAppSendsCardToChatWithMentionsAndIgnoresWebhook() {
        Mockito.when(config.feishuAppId()).thenReturn("cli_app");
        Mockito.when(config.feishuAppSecret()).thenReturn("app-secret-value");
        Mockito.when(config.feishuChatId()).thenReturn("oc_group_123");
        Mockito.when(config.feishuWebhook()).thenReturn("https://open.feishu.cn/open-apis/bot/v2/hook/secret-token-xyz");
        Mockito.when(config.feishuMentionOpenIds("product-service")).thenReturn(List.of("ou_owner_1"));
        Mockito.when(appSender.sendCard(Mockito.anyString(), Mockito.anyString(), Mockito.anyString(), Mockito.anyMap()))
                .thenReturn(new FeishuAppCardSender.SendResult(true, "HTTP 200 code=0"));

        service.notifyIncidentStarted(incident(), alert());

        Notification n = captured();
        assertEquals("feishu", n.getChannel());
        assertEquals("feishu-chat:oc_group_123", n.getReceiver());
        assertEquals("sent", n.getStatus());
        assertFalse(n.getContent().contains("<at"));
        assertFalse(n.getContent().contains("app-secret-value"));
        assertFalse(n.getReceiver().contains("app-secret-value"));
        Mockito.verifyNoInteractions(sender);

        ArgumentCaptor<Map<String, Object>> cardCaptor = ArgumentCaptor.forClass(Map.class);
        Mockito.verify(appSender).sendCard(
                Mockito.eq("cli_app"), Mockito.eq("app-secret-value"), Mockito.eq("oc_group_123"), cardCaptor.capture());
        String cardJson = String.valueOf(cardCaptor.getValue());
        assertTrue(cardJson.contains("<at id=ou_owner_1></at>"));
        assertTrue(cardJson.contains("http://localhost:5173/incidents/42"));
        assertFalse(cardJson.contains("app-secret-value"));
    }

    @Test
    void appFailureMarksFailedWithoutFallbackToWebhook() {
        Mockito.when(config.feishuAppId()).thenReturn("cli_app");
        Mockito.when(config.feishuAppSecret()).thenReturn("app-secret-value");
        Mockito.when(config.feishuChatId()).thenReturn("oc_group_123");
        Mockito.when(config.feishuWebhook()).thenReturn("https://open.feishu.cn/open-apis/bot/v2/hook/t");
        Mockito.when(appSender.sendCard(Mockito.anyString(), Mockito.anyString(), Mockito.anyString(), Mockito.anyMap()))
                .thenReturn(new FeishuAppCardSender.SendResult(false, "HTTP 200 code=230002"));

        service.notifyIncidentStarted(incident(), alert());

        Notification n = captured();
        assertEquals("feishu", n.getChannel());
        assertEquals("feishu-chat:oc_group_123", n.getReceiver());
        assertEquals("failed", n.getStatus());
        Mockito.verifyNoInteractions(sender);
    }

    @Test
    void appSenderExceptionIsSwallowedAndMarkedFailed() {
        Mockito.when(config.feishuAppId()).thenReturn("cli_app");
        Mockito.when(config.feishuAppSecret()).thenReturn("app-secret-value");
        Mockito.when(config.feishuChatId()).thenReturn("oc_group_123");
        Mockito.when(appSender.sendCard(Mockito.anyString(), Mockito.anyString(), Mockito.anyString(), Mockito.anyMap()))
                .thenThrow(new RuntimeException("boom"));

        service.notifyIncidentStarted(incident(), alert());

        Notification n = captured();
        assertEquals("feishu-chat:oc_group_123", n.getReceiver());
        assertEquals("failed", n.getStatus());
    }

    @Test
    void incompleteAppConfigFallsBackToWebhook() {
        String webhook = "https://open.feishu.cn/open-apis/bot/v2/hook/t";
        Mockito.when(config.feishuAppId()).thenReturn("cli_app");
        Mockito.when(config.feishuAppSecret()).thenReturn(null);
        Mockito.when(config.feishuChatId()).thenReturn("oc_group_123");
        Mockito.when(config.feishuWebhook()).thenReturn(webhook);
        Mockito.when(sender.send(Mockito.eq(webhook), Mockito.anyMap()))
                .thenReturn(new FeishuCardSender.SendResult(true, "HTTP 200 code=0"));

        service.notifyIncidentStarted(incident(), alert());

        Notification n = captured();
        assertEquals("feishu", n.getChannel());
        assertEquals("feishu-webhook", n.getReceiver());
        assertEquals("sent", n.getStatus());
        Mockito.verifyNoInteractions(appSender);
    }

    @Test
    void failedSendRecordsFailedButStillInserts() {
        Mockito.when(config.feishuWebhook()).thenReturn("https://open.feishu.cn/open-apis/bot/v2/hook/t");
        Mockito.when(sender.send(Mockito.anyString(), Mockito.anyMap()))
                .thenReturn(new FeishuCardSender.SendResult(false, "HTTP 500"));

        service.notifyIncidentStarted(incident(), alert());

        Notification n = captured();
        assertEquals("feishu", n.getChannel());
        assertEquals("failed", n.getStatus());
    }

    @Test
    void senderExceptionIsSwallowedAndMarkedFailed() {
        Mockito.when(config.feishuWebhook()).thenReturn("https://open.feishu.cn/open-apis/bot/v2/hook/t");
        Mockito.when(sender.send(Mockito.anyString(), Mockito.anyMap()))
                .thenThrow(new RuntimeException("boom"));

        service.notifyIncidentStarted(incident(), alert());

        assertEquals("failed", captured().getStatus());
    }

    @Test
    void cardContentContainsAllRequiredFields() {
        FeishuCardBuilder.Card card = FeishuCardBuilder.build(
                incident(), alert(), "http://localhost:5173");
        assertEquals("Investigation Started", card.title());
        for (String expected : List.of("HighCPU", "alertmanager", "high", "product-service",
                "2026-12-16 13:21:17", "INVESTIGATING")) {
            assertTrue(card.text().contains(expected), "missing " + expected + " in " + card.text());
        }
        assertTrue(String.valueOf(card.payload()).contains("http://localhost:5173/incidents/42"));
        assertFalse(String.valueOf(card.payload()).contains("<at "));
    }

    @Test
    void cardWithMentionsAddsAtTagButKeepsPlainText() {
        FeishuCardBuilder.Card card = FeishuCardBuilder.build(
                incident(), alert(), "http://localhost:5173", List.of("ou_owner_1"));
        assertTrue(String.valueOf(card.card()).contains("<at id=ou_owner_1></at>"));
        assertTrue(String.valueOf(card.payload()).contains("<at id=ou_owner_1></at>"));
        assertFalse(card.text().contains("<at"));
    }
}
