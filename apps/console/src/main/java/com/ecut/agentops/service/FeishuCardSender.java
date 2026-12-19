package com.ecut.agentops.service;

import java.util.Map;

/**
 * 飞书 Webhook 发送器抽象：便于测试注入假实现，真实实现为 HttpFeishuCardSender。
 */
public interface FeishuCardSender {

    /** 发送结果：ok 表示 HTTP 2xx 且飞书返回码为 0；detail 不含 Webhook 地址。 */
    record SendResult(boolean ok, String detail) {
    }

    SendResult send(String webhookUrl, Map<String, Object> payload);
}
