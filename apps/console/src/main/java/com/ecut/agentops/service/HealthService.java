package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 健康检查：Java 自身状态 + Python 引擎可达性 + 数据库连通性。
 * 任一依赖不可达都只降级标记，不抛异常。
 */
@Service
public class HealthService {

    private final ProjectConfig config;
    private final DataSource dataSource;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500)).build();

    public HealthService(ProjectConfig config, DataSource dataSource) {
        this.config = config;
        this.dataSource = dataSource;
    }

    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "UP");
        m.put("service", "agentops-console");
        m.put("dbConfigured", pingDatabase());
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

    /** 数据库连通性：SELECT 1，超时或异常均返回 false。 */
    boolean pingDatabase() {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT 1");
             ResultSet rs = ps.executeQuery()) {
            return rs.next();
        } catch (Exception e) {
            return false;
        }
    }
}
