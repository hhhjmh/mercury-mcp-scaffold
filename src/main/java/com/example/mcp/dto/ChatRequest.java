package com.example.mcp.dto;

/**
 * 问答接口请求，保持 JSON 字段 message 与原有契约一致。
 *
 * @param message 用户提交的四则运算问题，由 Controller 校验非空
 */
public record ChatRequest(String message) {
}
