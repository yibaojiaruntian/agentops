package com.ecut.agentops.web;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.service.InvitationService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 组织邀请接口：管理（admin）、公开预览、已登录用户接受。 */
@RestController
@RequestMapping("/api")
public class InvitationController {

    private final InvitationService invitationService;

    public InvitationController(InvitationService invitationService) {
        this.invitationService = invitationService;
    }

    public record CreateInviteRequest(String role, Integer expiresInDays) {
    }

    @PostMapping("/orgs/{orgId}/invites")
    public ApiResponse<Map<String, Object>> create(@PathVariable Long orgId,
                                                   @RequestBody(required = false) CreateInviteRequest req) {
        InvitationService.CreatedInvite created = invitationService.create(
                orgId, req == null ? null : req.role(), req == null ? null : req.expiresInDays());
        Map<String, Object> m = inviteView(created.invite());
        m.put("code", created.code());
        return ApiResponse.ok(m);
    }

    @GetMapping("/orgs/{orgId}/invites")
    public ApiResponse<List<Map<String, Object>>> list(@PathVariable Long orgId) {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (InvitationService.InviteView v : invitationService.list(orgId)) {
            out.add(inviteView(v));
        }
        return ApiResponse.ok(out);
    }

    @DeleteMapping("/orgs/{orgId}/invites/{inviteId}")
    public ApiResponse<Map<String, Object>> revoke(@PathVariable Long orgId,
                                                   @PathVariable Long inviteId) {
        invitationService.revoke(orgId, inviteId);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @GetMapping("/invites/{code}")
    public ApiResponse<Map<String, Object>> preview(@PathVariable String code) {
        InvitationService.InvitePreview p = invitationService.preview(code);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("valid", p.valid());
        m.put("orgId", p.orgId());
        m.put("orgName", p.orgName());
        m.put("role", p.role());
        m.put("expiresAt", p.expiresAt() == null ? null : p.expiresAt().toString());
        return ApiResponse.ok(m);
    }

    @PostMapping("/invites/{code}/accept")
    public ApiResponse<Map<String, Object>> accept(
            @PathVariable String code,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring(7).trim() : null;
        InvitationService.AcceptResult r = invitationService.accept(code, token, AuthContext.userId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orgId", r.orgId());
        m.put("orgName", r.orgName());
        m.put("role", r.role());
        m.put("alreadyMember", r.alreadyMember());
        return ApiResponse.ok(m);
    }

    private static Map<String, Object> inviteView(InvitationService.InviteView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.id());
        m.put("orgId", v.orgId());
        m.put("role", v.role());
        m.put("expiresAt", v.expiresAt() == null ? null : v.expiresAt().toString());
        m.put("maxUses", v.maxUses());
        m.put("usedCount", v.usedCount());
        m.put("revoked", v.revoked());
        m.put("createdAt", v.createdAt() == null ? null : v.createdAt().toString());
        return m;
    }
}
