package com.example.mcp.dto;

/**
 * 问答接口响应，保持 JSON 字段 answer 与原有契约一致。
 *
 * @param answer 模型完成 MCP 工具调用后生成的最终回答
 */
public record ChatResponse(String answer) {
}
