package com.example.mcp.service;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.mcp.config.McpClientConfig;
import com.example.mcp.dto.ChatResponse;
import com.example.mcp.dto.ChatResponse.ToolCall;
import com.example.mcp.exception.McpServerDisabledException;
import com.example.mcp.exception.UpstreamCallException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.stereotype.Service;

/**
 * 将已启用服务的工具提供给模型，由 Spring AI 将各轮工具结果传回模型，直至得到最终回答。
 */
@Service
public class ChatService {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatService.class);
    private static final int MAX_TOOL_CALLS = 8;
    private static final String SYSTEM_PROMPT = "根据用户意图和可用工具的描述，选择匹配的 MCP 工具完成任务。"
            + "只调用任务所需的工具，不能用自行推测代替工具执行。"
            + "每一步都必须使用对应工具取得结果。有依赖的步骤必须分轮调用，先等待上一步返回，"
            + "再用真实返回值按用户要求构造下一步的完整参数，不能猜测中间结果或并行发起依赖调用。"
            + "工具不可用或发生错误时不要编造结果。用中文简洁回答。";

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
     * @return 模型的最终回答及本次已返回结果的工具调用记录
     * @throws McpServerDisabledException 当前没有可用的 MCP 工具
     * @throws UpstreamCallException MCP 或模型调用失败、未执行工具或最终回答为空时抛出
     */
    public ChatResponse chat(String message) {
        // 限额和调用记录只属于当前请求，同一次问答的多轮工具调用共享它们。
        AtomicInteger callCount = new AtomicInteger();
        List<ToolCall> calls = new CopyOnWriteArrayList<>();
        ToolCallback[] callbacks = mcpClientConfig.chatTools().stream()
                .map(remote -> limitToolCalls(remote, callCount, calls))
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
            throw new UpstreamCallException("模型未执行 Tool Calling，请确认模型支持工具调用且任务有匹配的已启用工具");
        }
        if (answer == null || answer.isBlank()) {
            throw new UpstreamCallException("模型未返回最终回答");
        }
        return new ChatResponse(answer, List.copyOf(calls));
    }

    /**
     * 为单个远程工具增加请求级调用上限和来源记录。
     *
     * @param remote 已绑定来源服务的工具
     * @param callCount 当前问答内所有工具共用的尝试次数
     * @param calls 按回调完成顺序保存的调用记录
     * @return 保留原始工具定义的回调
     */
    private ToolCallback limitToolCalls(McpClientConfig.RemoteTool remote, AtomicInteger callCount,
                                        List<ToolCall> calls) {
        SyncMcpToolCallback delegate = remote.callback();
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
                    String result = delegate.call(input);
                    // 使用握手返回的服务名与原始工具名，记录中不保留入参和模型凭据。
                    calls.add(new ToolCall(remote.server(), delegate.getOriginalToolName()));
                    return result;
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
