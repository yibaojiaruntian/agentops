package com.ecut.agentops.web;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.service.AuthService;
import com.ecut.agentops.service.OrganizationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 认证与组织成员接口。 */
@RestController
@RequestMapping("/api")
public class AuthController {

    private final AuthService authService;
    private final OrganizationService orgService;

    public AuthController(AuthService authService, OrganizationService orgService) {
        this.authService = authService;
        this.orgService = orgService;
    }

    public record RegisterRequest(String username, String password, String displayName, String email,
                                  String inviteCode, String orgName) {
    }

    public record LoginRequest(String username, String password) {
    }

    public record CreateOrgRequest(String name) {
    }

    public record AddMemberRequest(String username, String role) {
    }

    public record RoleRequest(String role) {
    }

    @PostMapping("/auth/register")
    public ApiResponse<Map<String, Object>> register(@RequestBody RegisterRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        AuthService.LoginResult result = authService.register(new AuthService.RegisterCommand(
                req.username(), req.password(), req.displayName(), req.email(),
                req.inviteCode(), req.orgName()));
        return ApiResponse.ok(loginView(result));
    }

    @PostMapping("/auth/login")
    public ApiResponse<Map<String, Object>> login(@RequestBody LoginRequest req) {
        if (req == null || req.username() == null || req.password() == null) {
            throw new IllegalArgumentException("用户名与密码不能为空");
        }
        return ApiResponse.ok(loginView(authService.login(req.username(), req.password())));
    }

    @PostMapping("/auth/logout")
    public ApiResponse<Map<String, Object>> logout(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring(7) : null;
        authService.logout(token);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @GetMapping("/auth/me")
    public ApiResponse<Map<String, Object>> me() {
        return ApiResponse.ok(authService.me(AuthContext.userId(), AuthContext.orgId()));
    }

    @GetMapping("/orgs")
    public ApiResponse<List<AuthService.OrgView>> myOrgs() {
        return ApiResponse.ok(authService.orgsOf(AuthContext.userId()));
    }

    @PostMapping("/orgs")
    public ApiResponse<Map<String, Object>> createOrg(@RequestBody CreateOrgRequest req) {
        if (req == null || req.name() == null || req.name().isBlank()) {
            throw new IllegalArgumentException("组织名称不能为空");
        }
        var org = orgService.create(AuthContext.userId(), req.name());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", org.getId());
        m.put("name", org.getName());
        m.put("slug", org.getSlug());
        return ApiResponse.ok(m);
    }

    @GetMapping("/orgs/{orgId}/members")
    public ApiResponse<List<Map<String, Object>>> members(@PathVariable Long orgId) {
        return ApiResponse.ok(orgService.members(orgId));
    }

    @PostMapping("/orgs/{orgId}/members")
    public ApiResponse<Map<String, Object>> addMember(@PathVariable Long orgId,
                                                      @RequestBody AddMemberRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return ApiResponse.ok(orgService.addMember(orgId, req.username(), req.role()));
    }

    @org.springframework.web.bind.annotation.PatchMapping("/orgs/{orgId}/members/{userId}")
    public ApiResponse<Map<String, Object>> updateRole(@PathVariable Long orgId,
                                                       @PathVariable Long userId,
                                                       @RequestBody RoleRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return ApiResponse.ok(orgService.updateRole(orgId, userId, req.role()));
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/orgs/{orgId}/members/{userId}")
    public ApiResponse<Map<String, Object>> removeMember(@PathVariable Long orgId,
                                                         @PathVariable Long userId) {
        orgService.removeMember(orgId, userId);
        return ApiResponse.ok(Map.of("ok", true));
    }

    private static Map<String, Object> loginView(AuthService.LoginResult result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("token", result.token());
        m.put("user", AuthService.userView(result.user()));
        m.put("orgs", result.orgs());
        m.put("currentOrg", result.currentOrg());
        return m;
    }
}
