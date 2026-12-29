package com.example.mcp.dto;

import java.util.List;

/**
 * 一次聊天请求的回答和工具调用记录。
 *
 * @param answer 模型基于工具结果生成的回答
 * @param toolCalls 按回调完成顺序记录的工具调用
 */
public record ChatResponse(String answer, List<ToolCall> toolCalls) {
    /**
     * 描述一次已返回结果的 MCP 调用，不包含参数和凭据。
     *
     * @param server 初始化握手返回的服务名称
     * @param tool 服务端注册的原始工具名称
     */
    public record ToolCall(String server, String tool) {
    }
}
