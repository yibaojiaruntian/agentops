package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Python 诊断引擎客户端：POST {agentBaseUrl}/diagnose。
 *
 * <p>连接失败或超时统一抛 AgentUnavailableException，由编排层转成任务/事故 FAILED。
 */
@Component
public class AgentClient {

    private static final Logger log = LoggerFactory.getLogger(AgentClient.class);

    private final ProjectConfig config;
    private final ObjectMapper objectMapper = new ObjectMapper();
    // 显式 HTTP/1.1：JDK 默认会尝试 h2c 升级，Python uvicorn 的 h11 解析器会拒收该升级请求
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    public AgentClient(ProjectConfig config) {
        this.config = config;
    }

    /** Python 引擎不可达或返回错误。 */
    public static class AgentUnavailableException extends RuntimeException {
        public AgentUnavailableException(String message) {
            super(message);
        }
    }

    /** 派发结果：Python 侧返回的 traceId 与状态。 */
    public record DispatchResult(String traceId, String status) {
    }

    public DispatchResult dispatch(Map<String, Object> payload) {
        String url = config.agentBaseUrl() + "/diagnose";
        try {
            String body = objectMapper.writeValueAsString(payload);
            log.info("派发诊断请求: url={} bytes={} keys={}", url, body.length(), payload.keySet());
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                throw new AgentUnavailableException("诊断引擎返回 " + res.statusCode() + ": " + res.body()
                        + "（请求体字段: " + payload.keySet() + "）");
            }
            JsonNode node = objectMapper.readTree(res.body());
            if (node.path("code").asInt(-1) != 0) {
                throw new AgentUnavailableException("诊断引擎返回错误: " + node.path("message").asText());
            }
            JsonNode data = node.path("data");
            return new DispatchResult(data.path("traceId").asText(null), data.path("status").asText("QUEUED"));
        } catch (AgentUnavailableException e) {
            throw e;
        } catch (Exception e) {
            log.warn("调用诊断引擎失败: {}", e.toString());
            throw new AgentUnavailableException("诊断引擎不可达: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** 构造派发负载（事故、告警、回调地址与令牌、预算与轮数）。 */
    public Map<String, Object> buildPayload(Long taskId, Long incidentId, Map<String, Object> incident,
                                            java.util.List<Map<String, Object>> alerts,
                                            String model, int maxRounds, double maxBudget,
                                            String callbackUrl, String callbackToken) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId);
        payload.put("incidentId", incidentId);
        payload.put("incident", incident);
        payload.put("alerts", alerts);
        payload.put("model", model);
        payload.put("maxRounds", maxRounds);
        payload.put("maxBudgetYuan", maxBudget);
        Map<String, Object> callback = new LinkedHashMap<>();
        callback.put("url", callbackUrl);
        callback.put("token", callbackToken);
        payload.put("callback", callback);
        return payload;
    }
}