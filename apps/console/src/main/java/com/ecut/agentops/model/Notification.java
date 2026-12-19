package com.ecut.agentops.model;

import java.time.LocalDateTime;

/**
 * 通知记录（规格 6.9）。channel: slack / dingtalk / feishu / mock；status: sent / failed / mock。
 * sent_at 记录通知尝试时间，是否真实送达以 status 为准。
 */
public class Notification {

    private Long id;
    private Long incidentId;
    private String channel;
    private String receiver;
    private String title;
    private String content;
    private String status;
    private LocalDateTime sentAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getIncidentId() { return incidentId; }
    public void setIncidentId(Long incidentId) { this.incidentId = incidentId; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getReceiver() { return receiver; }
    public void setReceiver(String receiver) { this.receiver = receiver; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getSentAt() { return sentAt; }
    public void setSentAt(LocalDateTime sentAt) { this.sentAt = sentAt; }
}
