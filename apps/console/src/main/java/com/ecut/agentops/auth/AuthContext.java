package com.ecut.agentops.auth;

/**
 * 当前请求的认证上下文（ThreadLocal）：用户、当前组织与组织内角色。
 * Web 请求由 AuthFilter 写入并在请求结束时清理；非 Web 上下文（后台任务/单测）未设置时回退到默认组织 1 的系统上下文。
 */
public final class AuthContext {

    public static final long DEFAULT_ORG_ID = 1L;
    public static final String ROLE_ADMIN = "admin";
    public static final String ROLE_EDITOR = "editor";
    public static final String ROLE_VIEWER = "viewer";

    private static final ThreadLocal<Principal> CURRENT = new ThreadLocal<>();

    private AuthContext() {
    }

    /** 当前登录主体。 */
    public record Principal(Long userId, String username, String displayName, Long orgId, String role) {
        public boolean isAdmin() {
            return ROLE_ADMIN.equals(role);
        }

        public boolean canWrite() {
            return ROLE_ADMIN.equals(role) || ROLE_EDITOR.equals(role);
        }
    }

    public static void set(Principal principal) {
        CURRENT.set(principal);
    }

    public static Principal get() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }

    /** 当前组织 ID；未设置认证上下文时返回默认组织 1。 */
    public static Long orgId() {
        Principal p = CURRENT.get();
        return p == null || p.orgId() == null ? DEFAULT_ORG_ID : p.orgId();
    }

    /** 当前用户 ID；未设置时返回 null。 */
    public static Long userId() {
        Principal p = CURRENT.get();
        return p == null ? null : p.userId();
    }

    /** 当前角色；未设置时返回 admin（系统上下文/单测保持既有行为）。 */
    public static String role() {
        Principal p = CURRENT.get();
        return p == null ? ROLE_ADMIN : p.role();
    }
}
