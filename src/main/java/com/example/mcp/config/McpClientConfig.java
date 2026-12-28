package com.example.mcp.config;

import java.time.Duration;
import java.util.List;

import com.example.mcp.exception.UpstreamCallException;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

/**
 * 装配 ChatClient，并在首次 API 请求时连接本机 MCP Server。
 * 工具查询接口与问答服务共用同一发现快照，ChatClient 仅使用远程 MCP 回调。
 */
@Configuration(proxyBeanMethods = false)
public class McpClientConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(McpClientConfig.class);
    private static final String DEFAULT_PORT = "8080";
    private static final String MCP_ENDPOINT = "/mcp";
    private static final String CLIENT_NAME = "math-demo-client";
    private static final String CLIENT_VERSION = "1.0.0";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final Environment environment;
    private McpSyncClient client;
    private DiscoveredTools discovered;

    /**
     * 注入环境以读取应用实际监听端口，兼容测试的随机端口。
     *
     * @param environment Spring 配置环境
     */
    public McpClientConfig(Environment environment) {
        this.environment = environment;
    }

    /**
     * 使用官方自动配置的构建器创建 ChatClient，此时不访问 MCP 或注册本地工具。
     *
     * @param builder 官方 ChatClient 构建器
     * @return 由问答服务按请求绑定远程工具的 ChatClient
     */
    @Bean
    ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();
    }

    /**
     * 延迟完成 MCP 握手和工具发现，成功后复用客户端和不可变工具列表。
     * 同步保护首次连接，避免并发请求创建重复会话；失败不重试，由后续请求重新尝试。
     *
     * @return 同时供工具列表接口和 ChatClient 使用的发现快照
     * @throws UpstreamCallException MCP 握手或工具发现失败时抛出，并保留原始异常
     */
    public synchronized DiscoveredTools discoveredTools() {
        if (discovered != null) {
            return discovered;
        }
        McpSyncClient candidate = createClient();
        String operation = "初始化握手";
        try {
            candidate.initialize();
            operation = "工具发现";
            List<McpSchema.Tool> tools = List.copyOf(candidate.listTools().tools());
            ToolCallback[] callbacks = tools.stream()
                    .map(tool -> SyncMcpToolCallback.builder().mcpClient(candidate).tool(tool).build())
                    .toArray(ToolCallback[]::new);
            // 客户端 Provider 不注册为 Bean，防止 Server 再次导出远程工具，形成调用环路。
            discovered = new DiscoveredTools(tools, () -> callbacks.clone());
            client = candidate;
            LOGGER.info("MCP Client 初始化成功，发现工具数量：{}", tools.size());
            return discovered;
        } catch (RuntimeException exception) {
            LOGGER.error("MCP Client {}失败，异常类型：{}", operation, exception.getClass().getName());
            closeFailedClient(candidate, exception);
            throw new UpstreamCallException("本机 MCP " + operation + "失败，请确认 /mcp 已就绪", exception);
        }
    }

    private McpSyncClient createClient() {
        String port = environment.getProperty("local.server.port",
                environment.getProperty("server.port", DEFAULT_PORT));
        try {
            HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                    .builder("http://localhost:" + port)
                    .endpoint(MCP_ENDPOINT)
                    .connectTimeout(CONNECT_TIMEOUT)
                    .build();
            return McpClient.sync(transport)
                    .requestTimeout(REQUEST_TIMEOUT)
                    .clientInfo(new McpSchema.Implementation(CLIENT_NAME, CLIENT_VERSION))
                    .build();
        } catch (RuntimeException exception) {
            LOGGER.error("MCP Client 创建失败，异常类型：{}", exception.getClass().getName());
            throw new UpstreamCallException("本机 MCP 客户端创建失败", exception);
        }
    }

    private void closeFailedClient(McpSyncClient candidate, RuntimeException originalException) {
        try {
            candidate.closeGracefully();
        } catch (RuntimeException closeException) {
            // 清理失败不能覆盖最先发生的握手或发现异常。
            originalException.addSuppressed(closeException);
            LOGGER.warn("MCP 初始化失败后的会话清理失败，异常类型：{}", closeException.getClass().getName());
        }
    }

    /**
     * 在 Web Server 优雅停机前关闭连接自身的会话，避免长连接阻碍停机。
     * 同时保留销毁回调作为保障，重复调用不会重复关闭已经清理的客户端。
     */
    @PreDestroy
    @EventListener(ContextClosedEvent.class)
    synchronized void close() {
        if (client != null) {
            client.closeGracefully();
            client = null;
            discovered = null;
        }
    }

    /**
     * MCP 发现快照，工具元数据和回调严格来自同一次 tools/list 响应。
     *
     * @param tools 服务端实际返回的工具列表
     * @param provider 使用同一客户端执行 tools/call 的工具提供器
     */
    public record DiscoveredTools(List<McpSchema.Tool> tools, ToolCallbackProvider provider) {
    }
}
