package com.example.mcp.dto;

/**
 * 自然语言聊天请求。调用方只提交消息，由模型选择服务和工具。
 *
 * @param message 用户提交的自然语言任务，由控制器校验非空
 */
public record ChatRequest(String message) {
}
