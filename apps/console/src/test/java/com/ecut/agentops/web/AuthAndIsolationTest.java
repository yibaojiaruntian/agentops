package com.ecut.agentops.web;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 认证过滤、角色权限与组织隔离的接口级测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthAndIsolationTest {

    @Autowired private MockMvc mvc;
    @Autowired private AuthService authService;

    private String register(String username) throws Exception {
        var res = mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return res.replaceAll("(?s).*?\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    void protectedEndpointRequiresToken() throws Exception {
        mvc.perform(get("/api/incidents"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    @Test
    void publicHealthDoesNotRequireToken() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk());
    }

    @Test
    void viewerCannotWriteButCanRead() throws Exception {
        String alice = register("alice1");
        String bob = register("bob1");
        Long aliceOrg = orgOf(alice);
        try {
            // 把 bob 加进 alice 组织并设为 viewer
            mvc.perform(post("/api/orgs/" + aliceOrg + "/members")
                            .header("Authorization", "Bearer " + alice)
                            .header("X-Org-Id", String.valueOf(aliceOrg))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"bob1\",\"role\":\"viewer\"}"))
                    .andExpect(status().isOk());
        } finally {
            // 无需清理上下文
        }
        // bob 以 viewer 身份访问 alice 组织
        mvc.perform(get("/api/incidents")
                        .header("Authorization", "Bearer " + bob)
                        .header("X-Org-Id", String.valueOf(aliceOrg)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/incidents")
                        .header("Authorization", "Bearer " + bob)
                        .header("X-Org-Id", String.valueOf(aliceOrg))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"t\",\"serviceName\":\"product-service\",\"severity\":\"medium\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }

    @Test
    void crossOrgIncidentIsNotFound() throws Exception {
        String alice = register("alice2");
        String bob = register("bob2");
        // alice 在自己的组织创建事故
        var created = mvc.perform(post("/api/incidents")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"隔离测试\",\"serviceName\":\"product-service\",\"severity\":\"medium\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long incidentId = Long.parseLong(created.replaceAll("(?s).*?\"id\":(\\d+).*", "$1"));
        // bob 访问 alice 的事故应 404
        mvc.perform(get("/api/incidents/" + incidentId)
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
    }

    @Test
    void inviteCreatePreviewRegisterAcceptAndRevoke() throws Exception {
        String alice = register("alice9");
        Long aliceOrg = orgOf(alice);
        var created = mvc.perform(post("/api/orgs/" + aliceOrg + "/invites")
                        .header("Authorization", "Bearer " + alice)
                        .header("X-Org-Id", String.valueOf(aliceOrg))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"viewer\",\"expiresInDays\":7}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.code").exists())
                .andReturn().getResponse().getContentAsString();
        String code = created.replaceAll("(?s).*?\"code\":\"([^\"]+)\".*", "$1");
        long inviteId = Long.parseLong(created.replaceAll("(?s).*?\"id\":(\\d+).*", "$1"));
        mvc.perform(get("/api/invites/" + code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.role").value("viewer"));
        String carol = registerWithInvite("carol9", code);
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + carol))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentOrg.id").value(aliceOrg))
                .andExpect(jsonPath("$.data.currentOrg.role").value("viewer"))
                .andExpect(jsonPath("$.data.orgs.length()").value(1));
        mvc.perform(post("/api/incidents")
                        .header("Authorization", "Bearer " + carol)
                        .header("X-Org-Id", String.valueOf(aliceOrg))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"t\",\"serviceName\":\"product-service\",\"severity\":\"medium\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/invites/" + code + "/accept"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/orgs/" + aliceOrg + "/invites/" + inviteId)
                        .header("Authorization", "Bearer " + alice)
                        .header("X-Org-Id", String.valueOf(aliceOrg)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/invites/" + code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false));
    }

    @Test
    void viewerCannotManageInvites() throws Exception {
        String alice = register("alice10");
        Long aliceOrg = orgOf(alice);
        String bob = register("bob10");
        mvc.perform(post("/api/orgs/" + aliceOrg + "/members")
                        .header("Authorization", "Bearer " + alice)
                        .header("X-Org-Id", String.valueOf(aliceOrg))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bob10\",\"role\":\"viewer\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/orgs/" + aliceOrg + "/invites")
                        .header("Authorization", "Bearer " + bob)
                        .header("X-Org-Id", String.valueOf(aliceOrg))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"viewer\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
    }

    @Test
    void routePreflightRequiresAdminAndRejectsUnknownCapability() throws Exception {
        String alice = register("alice11");
        Long aliceOrg = orgOf(alice);
        String bob = register("bob11");
        mvc.perform(post("/api/orgs/" + aliceOrg + "/members")
                        .header("Authorization", "Bearer " + alice)
                        .header("X-Org-Id", String.valueOf(aliceOrg))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bob11\",\"role\":\"viewer\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/connectors/routes/preflight")
                        .header("Authorization", "Bearer " + bob)
                        .header("X-Org-Id", String.valueOf(aliceOrg))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capability\":\"logs.search\",\"source\":\"loki\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));

        mvc.perform(post("/api/connectors/routes/preflight")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capability\":\"logs.search\",\"source\":\"loki\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));

        // 管理员可通过权限拦截，非法能力由服务层返回 40001
        mvc.perform(post("/api/connectors/routes/preflight")
                        .header("Authorization", "Bearer " + alice)
                        .header("X-Org-Id", String.valueOf(aliceOrg))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capability\":\"no.such\",\"source\":\"loki\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("未知能力: no.such"));
    }

    private String registerWithInvite(String username, String code) throws Exception {
        var res = mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\",\"inviteCode\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return res.replaceAll("(?s).*?\"token\":\"([^\"]+)\".*", "$1");
    }

    private Long orgOf(String token) throws Exception {
        String body = mvc.perform(get("/api/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll("(?s).*?\"currentOrg\":\\{\"id\":(\\d+).*", "$1"));
    }

}
