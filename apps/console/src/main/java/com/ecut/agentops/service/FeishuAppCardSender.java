package com.ecut.agentops.service;

import java.util.Map;

/**
 * 飞书自建应用发送器抽象：以应用身份换票并把交互卡片发到指定群聊。
 * 真实实现为 HttpFeishuAppCardSender，测试可注入假实现。
 */
public interface FeishuAppCardSender {

    /** 发送结果：ok 表示换票与发送均成功；detail 不含应用密钥或 tenant_access_token。 */
    record SendResult(boolean ok, String detail) {
    }

    SendResult sendCard(String appId, String appSecret, String chatId, Map<String, Object> card);
}
