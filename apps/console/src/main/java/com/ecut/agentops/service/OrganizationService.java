package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.mapper.OrgMemberMapper;
import com.ecut.agentops.mapper.OrganizationMapper;
import com.ecut.agentops.mapper.UserMapper;
import com.ecut.agentops.model.OrgMember;
import com.ecut.agentops.model.Organization;
import com.ecut.agentops.model.User;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import com.ecut.agentops.web.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 组织与成员管理：成员列表、按用户名添加、改角色、移除（保护最后一个 admin）。 */
@Service
public class OrganizationService {

    private final OrganizationMapper orgMapper;
    private final OrgMemberMapper memberMapper;
    private final UserMapper userMapper;
    private final AuthService authService;

    public OrganizationService(OrganizationMapper orgMapper,
                               OrgMemberMapper memberMapper,
                               UserMapper userMapper,
                               AuthService authService) {
        this.orgMapper = orgMapper;
        this.memberMapper = memberMapper;
        this.userMapper = userMapper;
        this.authService = authService;
    }

    @Transactional
    public Organization create(Long userId, String name) {
        LocalDateTime now = LocalDateTime.now();
        Organization org = authService.createOrganization(name, "org-" + userId + "-" + now.atZone(java.time.ZoneId.systemDefault()).toEpochSecond(),
                userId, now);
        authService.addMember(org.getId(), userId, AuthService.ROLE_ADMIN, now);
        authService.ensureOrgInitialized(org.getId());
        return org;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> members(Long orgId) {
        requireMember(orgId, AuthContext.userId());
        List<Map<String, Object>> out = new ArrayList<>();
        for (OrgMember m : memberMapper.selectByOrgId(orgId)) {
            User u = userMapper.selectById(m.getUserId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("userId", m.getUserId());
            item.put("username", u == null ? "?" : u.getUsername());
            item.put("displayName", u == null ? "?" : u.getDisplayName());
            item.put("role", m.getRole());
            item.put("enabled", u != null && u.isEnabled());
            item.put("joinedAt", m.getCreatedAt() == null ? null : m.getCreatedAt().toString());
            out.add(item);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> addMember(Long orgId, String username, String role) {
        requireAdmin(orgId);
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        String normalizedRole = normalizeRole(role);
        User user = userMapper.selectByUsername(username.trim());
        if (user == null) {
            throw new NotFoundException("用户不存在: " + username);
        }
        if (memberMapper.select(orgId, user.getId()) != null) {
            throw new BusinessException(ErrorCode.BUSINESS_CONFLICT, "该用户已是组织成员");
        }
        authService.addMember(orgId, user.getId(), normalizedRole, LocalDateTime.now());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("userId", user.getId());
        item.put("username", user.getUsername());
        item.put("displayName", user.getDisplayName());
        item.put("role", normalizedRole);
        return item;
    }

    @Transactional
    public Map<String, Object> updateRole(Long orgId, Long userId, String role) {
        requireAdmin(orgId);
        String normalizedRole = normalizeRole(role);
        OrgMember member = memberMapper.select(orgId, userId);
        if (member == null) {
            throw new NotFoundException("成员不存在: " + userId);
        }
        if (AuthService.ROLE_ADMIN.equals(member.getRole()) && !AuthService.ROLE_ADMIN.equals(normalizedRole)) {
            ensureNotLastAdmin(orgId, userId);
        }
        memberMapper.updateRole(orgId, userId, normalizedRole);
        member.setRole(normalizedRole);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("userId", userId);
        item.put("role", normalizedRole);
        return item;
    }

    @Transactional
    public void removeMember(Long orgId, Long userId) {
        requireAdmin(orgId);
        OrgMember member = memberMapper.select(orgId, userId);
        if (member == null) {
            throw new NotFoundException("成员不存在: " + userId);
        }
        if (AuthService.ROLE_ADMIN.equals(member.getRole())) {
            ensureNotLastAdmin(orgId, userId);
        }
        memberMapper.delete(orgId, userId);
    }

    private void ensureNotLastAdmin(Long orgId, Long userId) {
        long admins = memberMapper.countByRole(orgId, AuthService.ROLE_ADMIN);
        if (admins <= 1) {
            throw new BusinessException(ErrorCode.BUSINESS_CONFLICT, "组织至少需要保留一个 admin");
        }
    }

    private void requireMember(Long orgId, Long userId) {
        if (userId == null || memberMapper.select(orgId, userId) == null) {
            throw new BusinessException(ErrorCode.AUTH_FORBIDDEN, "当前用户不属于该组织");
        }
    }

    private void requireAdmin(Long orgId) {
        Long userId = AuthContext.userId();
        OrgMember member = userId == null ? null : memberMapper.select(orgId, userId);
        if (member == null || !AuthService.ROLE_ADMIN.equals(member.getRole())) {
            throw new BusinessException(ErrorCode.AUTH_FORBIDDEN, "仅组织 admin 可管理成员");
        }
    }

    private static String normalizeRole(String role) {
        String r = role == null ? AuthService.ROLE_VIEWER : role.trim().toLowerCase();
        if (!AuthService.ROLES.contains(r)) {
            throw new IllegalArgumentException("非法角色（仅支持 admin / editor / viewer）: " + role);
        }
        return r;
    }
}
