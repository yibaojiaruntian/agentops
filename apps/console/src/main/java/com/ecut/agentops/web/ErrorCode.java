package com.ecut.agentops.web;

/** 错误码分类：AUTH_* / BUSINESS_* / VALIDATION_* / SYSTEM_*。 */
public enum ErrorCode {
    VALIDATION_BAD_REQUEST(40001, 400, "请求参数不合法"),
    VALIDATION_NOT_FOUND(40401, 404, "资源不存在"),
    AUTH_UNAUTHORIZED(40101, 401, "未认证"),
    AUTH_FORBIDDEN(40301, 403, "无权限"),
    TOO_MANY_REQUESTS(42901, 429, "请求过于频繁"),
    BUSINESS_CONFLICT(40901, 409, "业务冲突"),
    SYSTEM_INTERNAL_ERROR(50001, 500, "系统内部错误");

    private final int numeric;
    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int numeric, int httpStatus, String defaultMessage) {
        this.numeric = numeric;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int numeric() { return numeric; }
    public int httpStatus() { return httpStatus; }
    public String defaultMessage() { return defaultMessage; }
}
