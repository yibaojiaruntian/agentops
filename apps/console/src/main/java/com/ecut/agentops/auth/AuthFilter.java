package com.ecut.agentops.auth;

import com.ecut.agentops.service.AuthService;
import com.ecut.agentops.web.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 认证过滤器：解析 Bearer 会话，写入 AuthContext（用户、当前组织与组织内角色）。
 * 公开路径白名单放行；其余接口缺少或携带无效 token 时直接返回 40101。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AuthFilter extends OncePerRequestFilter {

    /** 无需登录即可访问的路径前缀。 */
    private static final List<String> PUBLIC_PREFIXES = List.of(
            "/api/auth/login",
            "/api/auth/register",
            "/api/health",
            "/api/webhook/",
            "/api/internal/",
            "/api/agent/tools/",
            "/error"
    );

    private final AuthService authService;

    public AuthFilter(AuthService authService) {
        this.authService = authService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/") || isPublic(path)) {
            chain.doFilter(request, response);
            return;
        }
        String header = request.getHeader("Authorization");
        String token = header != null && header.startsWith("Bearer ") ? header.substring(7).trim() : null;
        if (token == null || token.isEmpty()) {
            writeError(response, ErrorCode.AUTH_UNAUTHORIZED, "未登录或登录已过期");
            return;
        }
        Long requestedOrg = parseOrgId(request.getHeader("X-Org-Id"));
        try {
            AuthService.Authenticated auth = authService.authenticate(token, requestedOrg);
            AuthContext.set(new AuthContext.Principal(auth.user().getId(), auth.user().getUsername(),
                    auth.user().getDisplayName(), auth.orgId(), auth.role()));
            chain.doFilter(request, response);
        } catch (AuthService.AuthException e) {
            writeError(response, e.getErrorCode(), e.getMessage());
        } finally {
            AuthContext.clear();
        }
    }

    private boolean isPublic(String path) {
        // 邀请预览 GET /api/invites/{code} 公开；接受 POST /api/invites/{code}/accept 需要登录
        if (path.startsWith("/api/invites/") && !path.endsWith("/accept") && !path.equals("/api/invites")) {
            return true;
        }
        for (String prefix : PUBLIC_PREFIXES) {
            if (path.equals(prefix) || path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static Long parseOrgId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void writeError(HttpServletResponse response, ErrorCode code, String message)
            throws IOException {
        response.setStatus(code.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        String escaped = message == null ? code.defaultMessage()
                : message.replace("\\", "\\\\").replace("\"", "\\\"");
        response.getWriter().write("{\"code\":" + code.numeric()
                + ",\"message\":\"" + escaped + "\",\"data\":null}");
    }
}
