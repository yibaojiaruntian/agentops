package com.ecut.agentops.web;

/**
 * 统一响应体：{code, message, data}。
 * code=0 表示成功；非 0 为错误码（见 ErrorCode）。
 */
public record ApiResponse<T>(int code, String message, T data) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data);
    }

    public static <T> ApiResponse<T> error(ErrorCode code, String message) {
        return new ApiResponse<>(code.numeric(), message == null ? code.defaultMessage() : message, null);
    }
}
