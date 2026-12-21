package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.mapper.AuthSessionMapper;
import com.ecut.agentops.mapper.OrgInviteMapper;
import com.ecut.agentops.mapper.OrgMemberMapper;
import com.ecut.agentops.mapper.OrganizationMapper;
import com.ecut.agentops.mapper.UserMapper;
import com.ecut.agentops.model.AuthSession;
import com.ecut.agentops.model.OrgInvite;
import com.ecut.agentops.model.OrgMember;
import com.ecut.agentops.model.Organization;
import com.ecut.agentops.model.User;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import com.ecut.agentops.web.NotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 认证服务：注册、登录、登出、会话校验与组织上下文解析。
 * 会话使用可撤销的不透明 token，库中只保存 SHA-256；密码使用 BCrypt。
 */
@Service
public class AuthService {

    public static final String ROLE_ADMIN = AuthContext.ROLE_ADMIN;
    public static final String ROLE_EDITOR = AuthContext.ROLE_EDITOR;
    public static final String ROLE_VIEWER = AuthContext.ROLE_VIEWER;
    public static final List<String> ROLES = List.of(ROLE_ADMIN, ROLE_EDITOR, ROLE_VIEWER);

    public static final int SESSION_DAYS = 7;
    public static final int MAX_SESSIONS_PER_USER = 5;
    private static final int MAX_LOGIN_FAILURES = 10;
    private static final int LOGIN_WINDOW_MINUTES = 5;
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_-]{3,64}");
    private static final String DUMMY_HASH = new BCryptPasswordEncoder().encode("agentops-dummy-password");

    private final UserMapper userMapper;
    private final OrganizationMapper orgMapper;
    private final OrgMemberMapper memberMapper;
    private final AuthSessionMapper sessionMapper;
    private final OrgInviteMapper inviteMapper;
    private final ConnectorService connectorService;
    private final ManagedTopologyService topologyService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();
    private final Map<String, List<LocalDateTime>> loginFailures = new java.util.concurrent.ConcurrentHashMap<>();

    public AuthService(UserMapper userMapper,
                       OrganizationMapper orgMapper,
                       OrgMemberMapper memberMapper,
                       AuthSessionMapper sessionMapper,
                       OrgInviteMapper inviteMapper,
                       ConnectorService connectorService,
                       ManagedTopologyService topologyService) {
        this.userMapper = userMapper;
        this.orgMapper = orgMapper;
        this.memberMapper = memberMapper;
        this.sessionMapper = sessionMapper;
        this.inviteMapper = inviteMapper;
        this.connectorService = connectorService;
        this.topologyService = topologyService;
    }

    /** 注册时解析到的有效邀请。 */
    private record ResolvedInvite(Long inviteId, Organization org, String role) {
    }

    /** 认证失败（未登录/会话失效/非组织成员）。 */
    public static class AuthException extends RuntimeException {
        private final ErrorCode errorCode;

        public AuthException(ErrorCode errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public ErrorCode getErrorCode() {
            return errorCode;
        }
    }

    /** 认证结果：用户、当前组织与角色。 */
    public record Authenticated(User user, Long orgId, String role, AuthSession session) {
    }

    /** 组织视图（含当前用户在该组织的角色）。 */
    public record OrgView(Long id, String name, String slug, String role, boolean owner) {
    }

    /** 注册请求：inviteCode 存在时加入邀请所属组织，否则创建自己的组织。 */
    public record RegisterCommand(String username, String password, String displayName, String email,
                                  String inviteCode, String orgName) {
        public RegisterCommand(String username, String password, String displayName, String email) {
            this(username, password, displayName, email, null, null);
        }
    }

    /** 登录结果。 */
    public record LoginResult(String token, User user, List<OrgView> orgs, OrgView currentOrg) {
    }

    @Transactional
    public LoginResult register(RegisterCommand cmd) {
        if (cmd == null || cmd.username() == null || !USERNAME.matcher(cmd.username().trim()).matches()) {
            throw new IllegalArgumentException("用户名需为 3-64 位字母、数字、下划线或连字符");
        }
        String username = cmd.username().trim();
        if (cmd.password() == null || cmd.password().length() < 8) {
            throw new IllegalArgumentException("密码长度至少 8 位");
        }
        String displayName = cmd.displayName() == null || cmd.displayName().isBlank()
                ? username : cmd.displayName().trim();
        if (displayName.length() > 64) {
            throw new IllegalArgumentException("昵称不能超过 64 字符");
        }
        if (userMapper.selectByUsername(username) != null) {
            throw new BusinessException(ErrorCode.BUSINESS_CONFLICT, "用户名已存在");
        }
        LocalDateTime now = LocalDateTime.now();
        boolean firstUser = userMapper.count() == 0;
        // 先校验邀请码：无效时直接拒绝，不创建用户
        ResolvedInvite resolvedInvite = null;
        if (cmd.inviteCode() != null && !cmd.inviteCode().isBlank()) {
            resolvedInvite = resolveInviteForRegister(cmd.inviteCode());
        }
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(encoder.encode(cmd.password()));
        user.setDisplayName(displayName);
        user.setEmail(cmd.email() == null ? null : cmd.email().trim());
        user.setEnabled(true);
        user.setCreatedAt(now);
        userMapper.insert(user);

        Organization org;
        String joinedRole;
        if (resolvedInvite != null) {
            // 带邀请码：以邀请角色加入目标组织，不创建个人组织
            org = resolvedInvite.org();
            joinedRole = resolvedInvite.role();
            addMember(org.getId(), user.getId(), joinedRole, now);
            incrementInviteUsed(resolvedInvite.inviteId());
            ensureOrgInitialized(org.getId());
        } else if (firstUser) {
            // 首个用户加入默认组织（承接历史数据），并确保默认组织存在
            org = ensureDefaultOrg(user.getId());
            joinedRole = ROLE_ADMIN;
            addMember(org.getId(), user.getId(), ROLE_ADMIN, now);
            ensureOrgInitialized(org.getId());
        } else {
            String orgName = cmd.orgName() == null || cmd.orgName().isBlank()
                    ? username + " 的组织" : cmd.orgName().trim();
            org = createOrganization(orgName, "u" + user.getId(), user.getId(), now);
            joinedRole = ROLE_ADMIN;
            addMember(org.getId(), user.getId(), ROLE_ADMIN, now);
            ensureOrgInitialized(org.getId());
        }
        return issueSession(user, org.getId(), now);
    }

    @Transactional
    public LoginResult login(String username, String password) {
        String key = username == null ? "" : username.trim();
        checkLoginRate(key);
        User user = userMapper.selectByUsername(key);
        if (user == null) {
            encoder.matches(password == null ? "" : password, DUMMY_HASH);
            recordLoginFailure(key);
            throw new AuthException(ErrorCode.AUTH_UNAUTHORIZED, "用户名或密码错误");
        }
        if (!user.isEnabled()) {
            throw new AuthException(ErrorCode.AUTH_UNAUTHORIZED, "账号已停用");
        }
        if (password == null || !encoder.matches(password, user.getPasswordHash())) {
            recordLoginFailure(key);
            throw new AuthException(ErrorCode.AUTH_UNAUTHORIZED, "用户名或密码错误");
        }
        loginFailures.remove(key);
        List<OrgMember> memberships = memberMapper.selectByUserId(user.getId());
        Long orgId = memberships.isEmpty() ? ensureDefaultOrg(user.getId()).getId() : memberships.get(0).getOrgId();
        return issueSession(user, orgId, LocalDateTime.now());
    }

    @Transactional
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        AuthSession session = sessionMapper.selectByTokenHash(sha256(token.trim()));
        if (session != null) {
            sessionMapper.revoke(session.getId(), LocalDateTime.now());
        }
    }

    /** 校验 token 并解析当前组织与角色；requestedOrg 为空时用会话中的当前组织。 */
    @Transactional
    public Authenticated authenticate(String token, Long requestedOrg) {
        AuthSession session = sessionMapper.selectByTokenHash(sha256(token));
        LocalDateTime now = LocalDateTime.now();
        if (session == null || session.getRevokedAt() != null || session.getExpiresAt() == null
                || session.getExpiresAt().isBefore(now)) {
            throw new AuthException(ErrorCode.AUTH_UNAUTHORIZED, "未登录或登录已过期");
        }
        User user = userMapper.selectById(session.getUserId());
        if (user == null || !user.isEnabled()) {
            throw new AuthException(ErrorCode.AUTH_UNAUTHORIZED, "账号不存在或已停用");
        }
        Long orgId = requestedOrg != null ? requestedOrg : session.getCurrentOrgId();
        if (orgId == null) {
            orgId = AuthContext.DEFAULT_ORG_ID;
        }
        OrgMember member = memberMapper.select(orgId, user.getId());
        if (member == null) {
            throw new AuthException(ErrorCode.AUTH_FORBIDDEN, "当前用户不属于该组织");
        }
        if (requestedOrg != null && !requestedOrg.equals(session.getCurrentOrgId())) {
            sessionMapper.updateCurrentOrg(session.getId(), requestedOrg);
        }
        sessionMapper.touch(session.getId(), now, now.plusDays(SESSION_DAYS));
        return new Authenticated(user, orgId, member.getRole(), session);
    }

    /** 当前用户信息与可访问组织（用于 /api/auth/me）。 */
    @Transactional(readOnly = true)
    public Map<String, Object> me(Long userId, Long orgId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new AuthException(ErrorCode.AUTH_UNAUTHORIZED, "用户不存在");
        }
        List<OrgView> orgs = orgsOf(userId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user", userView(user));
        m.put("orgs", orgs);
        m.put("currentOrg", orgs.stream().filter(o -> o.id().equals(orgId)).findFirst().orElse(null));
        return m;
    }

    public List<OrgView> orgsOf(Long userId) {
        List<OrgView> out = new ArrayList<>();
        for (OrgMember member : memberMapper.selectByUserId(userId)) {
            Organization org = orgMapper.selectById(member.getOrgId());
            if (org != null) {
                out.add(new OrgView(org.getId(), org.getName(), org.getSlug(), member.getRole(),
                        userId.equals(org.getOwnerUserId())));
            }
        }
        return out;
    }

    public static Map<String, Object> userView(User user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", user.getId());
        m.put("username", user.getUsername());
        m.put("displayName", user.getDisplayName());
        m.put("email", user.getEmail());
        m.put("enabled", user.isEnabled());
        m.put("createdAt", user.getCreatedAt() == null ? null : user.getCreatedAt().toString());
        return m;
    }

    /** 确保默认组织存在并归属首个管理员。 */
    @Transactional
    public Organization ensureDefaultOrg(Long ownerUserId) {
        Organization org = orgMapper.selectBySlug("default");
        if (org == null) {
            LocalDateTime now = LocalDateTime.now();
            org = new Organization();
            org.setName("默认组织");
            org.setSlug("default");
            org.setOwnerUserId(ownerUserId);
            org.setCreatedAt(now);
            org.setUpdatedAt(now);
            orgMapper.insert(org);
            return org;
        }
        if (org.getOwnerUserId() == null && ownerUserId != null) {
            orgMapper.updateOwner(org.getId(), ownerUserId);
            org.setOwnerUserId(ownerUserId);
        }
        return org;
    }

    @Transactional
    public Organization createOrganization(String name, String slug, Long ownerUserId, LocalDateTime now) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("组织名称不能为空");
        }
        if (name.trim().length() > 128) {
            throw new IllegalArgumentException("组织名称不能超过 128 字符");
        }
        String safeSlug = slug == null ? "" : slug.trim().toLowerCase();
        if (!safeSlug.matches("[a-z0-9-]{1,64}")) {
            safeSlug = "org-" + System.currentTimeMillis();
        }
        String base = safeSlug;
        int suffix = 1;
        while (orgMapper.selectBySlug(safeSlug) != null) {
            safeSlug = base + "-" + (suffix++);
        }
        Organization org = new Organization();
        org.setName(name.trim());
        org.setSlug(safeSlug);
        org.setOwnerUserId(ownerUserId);
        org.setCreatedAt(now);
        org.setUpdatedAt(now);
        orgMapper.insert(org);
        return org;
    }

    public void addMember(Long orgId, Long userId, String role, LocalDateTime now) {
        OrgMember member = new OrgMember();
        member.setOrgId(orgId);
        member.setUserId(userId);
        member.setRole(role);
        member.setCreatedAt(now);
        memberMapper.insert(member);
    }

    /** 新组织初始化：内置连接器与拓扑种子。 */
    public void ensureOrgInitialized(Long orgId) {
        connectorService.syncBuiltins(orgId);
        topologyService.ensureSeed(orgId);
    }

    /** 注册时解析邀请码：不存在/过期/撤销/次数耗尽抛可读错误。 */
    private ResolvedInvite resolveInviteForRegister(String code) {
        OrgInvite invite = inviteMapper.selectByCodeHash(sha256(code.trim().toUpperCase()));
        if (invite == null) {
            throw new NotFoundException("邀请码不存在或已失效");
        }
        Organization org = orgMapper.selectById(invite.getOrgId());
        if (org == null) {
            throw new NotFoundException("邀请码不存在或已失效");
        }
        LocalDateTime now = LocalDateTime.now();
        boolean expired = invite.getExpiresAt() == null || invite.getExpiresAt().isBefore(now);
        boolean revoked = invite.getRevokedAt() != null;
        int max = invite.getMaxUses() == null ? 0 : invite.getMaxUses();
        int used = invite.getUsedCount() == null ? 0 : invite.getUsedCount();
        if (expired || revoked || (max > 0 && used >= max)) {
            throw new BusinessException(ErrorCode.VALIDATION_BAD_REQUEST, "邀请已过期、已撤销或已失效");
        }
        return new ResolvedInvite(invite.getId(), org, invite.getRole());
    }

    private void incrementInviteUsed(Long inviteId) {
        if (inviteId != null) {
            inviteMapper.incrementUsed(inviteId);
        }
    }

    /** 把指定 token 对应会话的当前组织切换到目标组织（接受邀请后调用）。 */
    public void switchSessionOrg(String token, Long orgId) {
        if (token == null || token.isBlank() || orgId == null) {
            return;
        }
        AuthSession session = sessionMapper.selectByTokenHash(sha256(token.trim()));
        if (session != null) {
            sessionMapper.updateCurrentOrg(session.getId(), orgId);
        }
    }

    private LoginResult issueSession(User user, Long orgId, LocalDateTime now) {
        // 有效会话超过上限时撤销最旧的
        List<AuthSession> active = sessionMapper.selectActiveByUserId(user.getId(), now);
        if (active.size() >= MAX_SESSIONS_PER_USER) {
            active.sort(java.util.Comparator.comparing(AuthSession::getLastSeenAt));
            int remove = active.size() - MAX_SESSIONS_PER_USER + 1;
            for (int i = 0; i < remove && i < active.size(); i++) {
                sessionMapper.revoke(active.get(i).getId(), now);
            }
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        AuthSession session = new AuthSession();
        session.setUserId(user.getId());
        session.setCurrentOrgId(orgId);
        session.setTokenHash(sha256(token));
        session.setCreatedAt(now);
        session.setLastSeenAt(now);
        session.setExpiresAt(now.plusDays(SESSION_DAYS));
        sessionMapper.insert(session);
        List<OrgView> orgs = orgsOf(user.getId());
        OrgView current = orgs.stream().filter(o -> o.id().equals(orgId)).findFirst().orElse(null);
        return new LoginResult(token, user, orgs, current);
    }

    private void checkLoginRate(String username) {
        List<LocalDateTime> failures = loginFailures.get(username);
        if (failures == null) {
            return;
        }
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(LOGIN_WINDOW_MINUTES);
        failures.removeIf(t -> t.isBefore(threshold));
        if (failures.size() >= MAX_LOGIN_FAILURES) {
            throw new AuthException(ErrorCode.TOO_MANY_REQUESTS, "登录失败次数过多，请稍后再试");
        }
    }

    private void recordLoginFailure(String username) {
        loginFailures.computeIfAbsent(username, k -> new java.util.concurrent.CopyOnWriteArrayList<>())
                .add(LocalDateTime.now());
    }

    public static String sha256(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
