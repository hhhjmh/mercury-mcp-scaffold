package com.example.mcp.service;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.mcp.config.McpClientConfig;
import com.example.mcp.exception.UpstreamCallException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.stereotype.Service;

/**
 * 调用 ChatClient 完成问答，让模型通过 MCP Client 访问服务端工具，不执行本地计算兜底。
 */
@Service
public class ChatService {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatService.class);
    private static final int MAX_TOOL_CALLS = 8;
    private static final String SYSTEM_PROMPT = "你是四则运算助手。必须使用提供的MCP工具计算，不可自行口算。"
            + "多步计算按依赖顺序调用工具。工具返回错误时向用户解释错误，不要编造结果。用中文简洁回答。";

    private final ChatClient chatClient;
    private final McpClientConfig mcpClientConfig;

    /**
     * 注入模型客户端和共享的 MCP 发现来源。
     *
     * @param chatClient 官方 ChatClient
     * @param mcpClientConfig 延迟连接本机 MCP Server 的配置
     */
    public ChatService(ChatClient chatClient, McpClientConfig mcpClientConfig) {
        this.chatClient = chatClient;
        this.mcpClientConfig = mcpClientConfig;
    }

    /**
     * 将用户消息交给模型，执行远程工具调用并获取最终回答。
     *
     * @param message Controller 已校验的非空用户消息
     * @return 模型基于 MCP 工具结果生成的回答
     * @throws UpstreamCallException MCP 或模型调用失败、未执行工具或最终回答为空时抛出
     */
    public String chat(String message) {
        AtomicInteger callCount = new AtomicInteger();
        ToolCallback[] callbacks = Arrays.stream(mcpClientConfig.discoveredTools().provider().getToolCallbacks())
                .map(delegate -> limitToolCalls(delegate, callCount))
                .toArray(ToolCallback[]::new);
        String answer;
        try {
            answer = chatClient.prompt()
                    .system(SYSTEM_PROMPT)
                    .user(message)
                    .toolCallbacks(callbacks)
                    .call()
                    .content();
        } catch (UpstreamCallException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            // 这里只在模型调用边界封装异常，原始原因保留在 cause 中，避免敏感响应外泄。
            LOGGER.error("LLM 调用失败，异常类型：{}", exception.getClass().getName());
            throw new UpstreamCallException("模型调用失败，请检查连接、API Key和Tool Calling能力", exception);
        }
        if (callCount.get() == 0) {
            throw new UpstreamCallException("模型未执行 Tool Calling，请选用支持工具调用的模型并提交四则运算问题");
        }
        if (answer == null || answer.isBlank()) {
            throw new UpstreamCallException("模型未返回最终回答");
        }
        return answer;
    }

    private ToolCallback limitToolCalls(ToolCallback delegate, AtomicInteger callCount) {
        return new ToolCallback() {
            /**
             * 保留远程工具定义，不修改名称、参数或 Schema。
             *
             * @return 从 MCP 发现的工具定义
             */
            @Override
            public ToolDefinition getToolDefinition() {
                return delegate.getToolDefinition();
            }

            /**
             * 在请求级调用次数限制内，通过官方 MCP 回调执行远程工具。
             *
             * @param input 模型提供的 JSON 工具参数
             * @return MCP 返回的工具结果
             * @throws UpstreamCallException 超过调用次数限制时抛出
             * @throws ToolExecutionException MCP 工具执行失败时抛出，由 Spring AI 处理为模型工具消息
             */
            @Override
            public String call(String input) {
                if (callCount.incrementAndGet() > MAX_TOOL_CALLS) {
                    throw new UpstreamCallException("工具调用超过" + MAX_TOOL_CALLS + "次，请简化问题");
                }
                try {
                    return delegate.call(input);
                } catch (ToolExecutionException exception) {
                    LOGGER.warn("MCP 工具调用失败，工具名称：{}，异常类型：{}",
                            delegate.getToolDefinition().name(), exception.getClass().getName());
                    // 保留异常类型，继续由 Spring AI 转换为模型可读的工具错误消息。
                    throw exception;
                }
            }
        };
    }
}
