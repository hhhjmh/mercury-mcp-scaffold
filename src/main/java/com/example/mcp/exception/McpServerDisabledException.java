package com.example.mcp.exception;

import java.io.Serial;

/**
 * 当前接口没有可用的 MCP 服务，由 REST 异常处理器转换为 HTTP 503。
 */
public class McpServerDisabledException extends IllegalStateException {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message 可直接返回给调用方的服务不可用原因
     */
    public McpServerDisabledException(String message) {
        super(message);
    }
}
