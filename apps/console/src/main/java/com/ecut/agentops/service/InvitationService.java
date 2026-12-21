package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.mapper.OrgInviteMapper;
import com.ecut.agentops.mapper.OrgMemberMapper;
import com.ecut.agentops.mapper.OrganizationMapper;
import com.ecut.agentops.model.OrgInvite;
import com.ecut.agentops.model.OrgMember;
import com.ecut.agentops.model.Organization;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import com.ecut.agentops.web.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组织邀请：生成/列出/撤销邀请，公开预览，接受邀请加入组织并切换当前会话组织。
 * 邀请码明文只在创建时返回一次，库中只保存 SHA-256。
 */
@Service
public class InvitationService {

    public static final int DEFAULT_EXPIRES_DAYS = 7;
    public static final int MAX_EXPIRES_DAYS = 30;
    public static final int DEFAULT_MAX_USES = 0; // 0 表示不限次数

    private final OrgInviteMapper inviteMapper;
    private final OrganizationMapper orgMapper;
    private final OrgMemberMapper memberMapper;
    private final AuthService authService;
    private final SecureRandom random = new SecureRandom();

    public InvitationService(OrgInviteMapper inviteMapper,
                             OrganizationMapper orgMapper,
                             OrgMemberMapper memberMapper,
                             AuthService authService) {
        this.inviteMapper = inviteMapper;
        this.orgMapper = orgMapper;
        this.memberMapper = memberMapper;
        this.authService = authService;
    }

    /** 邀请视图（不含明文 code）。 */
    public record InviteView(Long id, Long orgId, String role, LocalDateTime expiresAt,
                             int maxUses, int usedCount, boolean revoked, LocalDateTime createdAt) {
    }

    /** 创建结果：包含只返回一次的明文邀请码。 */
    public record CreatedInvite(InviteView invite, String code) {
    }

    /** 公开预览：只给组织名与角色，不泄露成员/事故。 */
    public record InvitePreview(Long orgId, String orgName, String role, LocalDateTime expiresAt, boolean valid) {
    }

    /** 接受邀请结果。 */
    public record AcceptResult(Long orgId, String orgName, String role, boolean alreadyMember) {
    }

    /** 邀请校验结果（注册与接受共用）。 */
    public record ResolvedInvite(OrgInvite invite, Organization org) {
    }

    @Transactional
    public CreatedInvite create(Long orgId, String role, Integer expiresInDays) {
        requireAdmin(orgId);
        String normalizedRole = normalizeRole(role);
        int days = expiresInDays == null ? DEFAULT_EXPIRES_DAYS : expiresInDays;
        if (days < 1 || days > MAX_EXPIRES_DAYS) {
            throw new IllegalArgumentException("有效期需在 1-" + MAX_EXPIRES_DAYS + " 天之间");
        }
        LocalDateTime now = LocalDateTime.now();
        String code = generateCode();
        OrgInvite invite = new OrgInvite();
        invite.setOrgId(orgId);
        invite.setCodeHash(AuthService.sha256(code));
        invite.setRole(normalizedRole);
        invite.setCreatedBy(AuthContext.userId());
        invite.setExpiresAt(now.plusDays(days));
        invite.setMaxUses(DEFAULT_MAX_USES);
        invite.setUsedCount(0);
        invite.setCreatedAt(now);
        inviteMapper.insert(invite);
        return new CreatedInvite(toView(invite), code);
    }

    @Transactional(readOnly = true)
    public List<InviteView> list(Long orgId) {
        requireAdmin(orgId);
        List<InviteView> out = new ArrayList<>();
        for (OrgInvite invite : inviteMapper.selectByOrgId(orgId)) {
            out.add(toView(invite));
        }
        return out;
    }

    @Transactional
    public void revoke(Long orgId, Long inviteId) {
        requireAdmin(orgId);
        OrgInvite invite = inviteMapper.selectById(inviteId);
        if (invite == null || !orgId.equals(invite.getOrgId())) {
            throw new NotFoundException("邀请不存在: " + inviteId);
        }
        inviteMapper.revoke(inviteId, LocalDateTime.now());
    }

    /** 公开预览：有效返回组织名与角色；无效/过期/撤销返回 valid=false（不泄露组织信息）。 */
    @Transactional(readOnly = true)
    public InvitePreview preview(String code) {
        OrgInvite invite = findByCode(code);
        if (invite == null) {
            throw new NotFoundException("邀请码不存在或已失效");
        }
        Organization org = orgMapper.selectById(invite.getOrgId());
        if (org == null) {
            throw new NotFoundException("邀请码不存在或已失效");
        }
        boolean valid = isValid(invite, LocalDateTime.now());
        if (!valid) {
            return new InvitePreview(null, null, invite.getRole(), invite.getExpiresAt(), false);
        }
        return new InvitePreview(org.getId(), org.getName(), invite.getRole(), invite.getExpiresAt(), true);
    }

    /** 校验邀请码（注册时用）：无效/过期/撤销/次数耗尽抛可读业务错误。 */
    @Transactional(readOnly = true)
    public ResolvedInvite resolveForUse(String code) {
        OrgInvite invite = findByCode(code);
        if (invite == null) {
            throw new NotFoundException("邀请码不存在或已失效");
        }
        Organization org = orgMapper.selectById(invite.getOrgId());
        if (org == null) {
            throw new NotFoundException("邀请码不存在或已失效");
        }
        if (!isValid(invite, LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.VALIDATION_BAD_REQUEST, "邀请已过期、已撤销或已失效");
        }
        return new ResolvedInvite(invite, org);
    }

    /** 已登录用户接受邀请：加入组织（幂等）并切换当前会话组织。 */
    @Transactional
    public AcceptResult accept(String code, String token, Long userId) {
        if (userId == null) {
            throw new BusinessException(ErrorCode.AUTH_UNAUTHORIZED, "请先登录");
        }
        ResolvedInvite resolved = resolveForUse(code);
        OrgInvite invite = resolved.invite();
        Organization org = resolved.org();
        OrgMember existing = memberMapper.select(org.getId(), userId);
        boolean already = existing != null;
        if (!already) {
            authService.addMember(org.getId(), userId, invite.getRole(), LocalDateTime.now());
            inviteMapper.incrementUsed(invite.getId());
        }
        // 把当前会话的当前组织切到目标组织
        authService.switchSessionOrg(token, org.getId());
        String role = already ? existing.getRole() : invite.getRole();
        return new AcceptResult(org.getId(), org.getName(), role, already);
    }

    /** 邀请码格式 AOP-XXXX-XXXX；库中只存 SHA-256。 */
    String generateCode() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder("AOP-");
        for (int i = 0; i < 8; i++) {
            if (i == 4) {
                sb.append('-');
            }
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private OrgInvite findByCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return inviteMapper.selectByCodeHash(AuthService.sha256(code.trim().toUpperCase()));
    }

    private static boolean isValid(OrgInvite invite, LocalDateTime now) {
        if (invite.getRevokedAt() != null) {
            return false;
        }
        if (invite.getExpiresAt() == null || invite.getExpiresAt().isBefore(now)) {
            return false;
        }
        int max = invite.getMaxUses() == null ? 0 : invite.getMaxUses();
        int used = invite.getUsedCount() == null ? 0 : invite.getUsedCount();
        return max == 0 || used < max;
    }

    private void requireAdmin(Long orgId) {
        Long userId = AuthContext.userId();
        OrgMember member = userId == null ? null : memberMapper.select(orgId, userId);
        if (member == null || !AuthService.ROLE_ADMIN.equals(member.getRole())) {
            throw new BusinessException(ErrorCode.AUTH_FORBIDDEN, "仅组织 admin 可管理邀请");
        }
    }

    private static String normalizeRole(String role) {
        String r = role == null ? AuthService.ROLE_VIEWER : role.trim().toLowerCase();
        if (!AuthService.ROLES.contains(r)) {
            throw new IllegalArgumentException("非法角色（仅支持 admin / editor / viewer）: " + role);
        }
        return r;
    }

    private static InviteView toView(OrgInvite invite) {
        return new InviteView(
                invite.getId(), invite.getOrgId(), invite.getRole(), invite.getExpiresAt(),
                invite.getMaxUses() == null ? 0 : invite.getMaxUses(),
                invite.getUsedCount() == null ? 0 : invite.getUsedCount(),
                invite.getRevokedAt() != null, invite.getCreatedAt());
    }
}
