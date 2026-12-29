package com.example.mcp.controller;

import com.example.mcp.dto.ChatRequest;
import com.example.mcp.dto.ChatResponse;
import com.example.mcp.service.ChatService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 接收问答 HTTP 请求并校验输入，将模型和 MCP 调用交给问答服务。
 */
@RestController
public class ChatController {
    private final ChatService chatService;

    /**
     * 注入问答服务。
     *
     * @param chatService 负责 ChatClient 调用的服务
     */
    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    /**
     * 校验自然语言消息，交给问答服务执行模型选择的工具。
     *
     * @param request 包含 message 字段的请求
     * @return 包含回答和工具调用记录的响应
     * @throws com.example.mcp.exception.McpServerDisabledException 没有可用的 MCP 工具
     * @throws IllegalArgumentException 消息为空时抛出
     * @throws com.example.mcp.exception.UpstreamCallException 上游调用失败时抛出
     */
    @PostMapping("/api/chat")
    public ChatResponse chat(@RequestBody ChatRequest request) {
        if (request.message() == null || request.message().isBlank()) {
            throw new IllegalArgumentException("message不能为空");
        }
        return chatService.chat(request.message());
    }
}
