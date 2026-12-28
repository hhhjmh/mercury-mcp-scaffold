package com.example.mcp.dto;

import java.util.List;

/** 保留 answer，附带本次实际执行的 MCP 调用，不记录输入参数和凭据。 */
public record ChatResponse(String answer, List<ToolCall> toolCalls) {
    public record ToolCall(String server, String tool) {
    }
}
