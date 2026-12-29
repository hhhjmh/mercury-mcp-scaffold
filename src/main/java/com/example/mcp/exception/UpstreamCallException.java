package com.example.mcp.exception;

import java.io.Serial;

/**
 * 封装可向用户展示的上游调用错误，隔离第三方异常中的敏感响应内容。
 */
public class UpstreamCallException extends IllegalStateException {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 创建没有底层异常的调用错误。
     *
     * @param message 不含敏感信息的中文错误说明
     */
    public UpstreamCallException(String message) {
        super(message);
    }

    /**
     * 创建保留原始异常原因的调用错误。
     *
     * @param message 不含敏感信息的中文错误说明
     * @param cause 原始异常，仅供排查，不能直接写入 HTTP 响应或业务日志
     */
    public UpstreamCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
