package com.ecut.agentops.auth;

import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Arrays;

/** 角色权限拦截：读取 @RequireRole 并校验当前组织角色。 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        RequireRole required = method.getMethodAnnotation(RequireRole.class);
        if (required == null) {
            required = method.getBeanType().getAnnotation(RequireRole.class);
        }
        if (required == null) {
            return true;
        }
        String role = AuthContext.role();
        if (Arrays.stream(required.value()).noneMatch(r -> r.equals(role))) {
            throw new BusinessException(ErrorCode.AUTH_FORBIDDEN,
                    "当前角色无权执行该操作（需要 " + String.join("/", required.value()) + "）");
        }
        return true;
    }
}
