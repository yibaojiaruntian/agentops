package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class HealthService {

    private final ProjectConfig config;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500)).build();

    public HealthService(ProjectConfig config) {
        this.config = config;
    }

    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "UP");
        m.put("service", "agentops-console");
        m.put("dbConfigured", config.isMysqlPasswordConfigured());
        m.put("agentReachable", pingAgent());
        m.put("agentBaseUrl", config.agentBaseUrl());
        return m;
    }

    boolean pingAgent() {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(config.agentBaseUrl() + "/health"))
                    .timeout(Duration.ofMillis(500)).GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            return res.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }
}
