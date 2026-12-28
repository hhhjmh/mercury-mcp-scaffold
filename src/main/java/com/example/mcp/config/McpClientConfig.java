package com.example.mcp.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.mcp.exception.McpServerDisabledException;
import com.example.mcp.exception.UpstreamCallException;
import com.example.mcp.registry.McpServerRegistry;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

/** 每个已启用的服务按需建立独立会话，工具发现及调用始终使用同一个客户端。 */
@Configuration(proxyBeanMethods = false)
public class McpClientConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(McpClientConfig.class);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final Environment environment;
    private final McpServerRegistry registry;
    private final Map<String, Session> sessions = new LinkedHashMap<>();

    public McpClientConfig(Environment environment, McpServerRegistry registry) {
        this.environment = environment;
        this.registry = registry;
    }

    @Bean
    ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();
    }

    /** 保留原有 /api/mcp/tools 的数学工具查询契约。 */
    public synchronized List<McpSchema.Tool> mathTools() {
        String endpoint = registry.endpoint("math")
                .orElseThrow(() -> new McpServerDisabledException("数学 MCP 服务（math）未启用"));
        return sessions.computeIfAbsent(endpoint, this::connect).tools();
    }

    /** 将各服务的工具交给模型选择，回调只在客户端使用，不注册为服务端 Bean。 */
    public synchronized List<RemoteTool> chatTools() {
        var available = new ArrayList<RemoteTool>();
        var names = new HashSet<String>();
        for (String endpoint : registry.activeEndpoints()) {
            var session = sessions.computeIfAbsent(endpoint, this::connect);
            for (var tool : session.callbacks()) {
                String name = tool.callback().getToolDefinition().name();
                if (!names.add(name)) {
                    throw new UpstreamCallException("多个 MCP 服务存在同名工具，无法确定调用目标：" + name);
                }
                available.add(tool);
            }
        }
        if (available.isEmpty()) {
            throw new McpServerDisabledException("没有已启用且可供聊天调用的 MCP 工具");
        }
        return List.copyOf(available);
    }

    private Session connect(String endpoint) {
        McpSyncClient client = createClient(endpoint);
        String operation = "初始化握手";
        try {
            String server = client.initialize().serverInfo().name();
            operation = "工具发现";
            var tools = List.copyOf(client.listTools().tools());
            var callbacks = tools.stream()
                    .map(tool -> new RemoteTool(server, SyncMcpToolCallback.builder()
                            .mcpClient(client).tool(tool).build()))
                    .toList();
            LOGGER.info("MCP Client 已连接 {} ({})，发现 {} 个工具", server, endpoint, tools.size());
            return new Session(client, tools, callbacks);
        } catch (RuntimeException failure) {
            closeClient(client);
            throw new UpstreamCallException("本机 MCP " + operation + "失败，请确认 " + endpoint + " 已就绪", failure);
        }
    }

    private McpSyncClient createClient(String endpoint) {
        String port = environment.getProperty("local.server.port", environment.getProperty("server.port", "8080"));
        try {
            var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                    .endpoint(endpoint).connectTimeout(CONNECT_TIMEOUT).build();
            return McpClient.sync(transport)
                    .requestTimeout(REQUEST_TIMEOUT)
                    .clientInfo(new McpSchema.Implementation("mercury-chat-client", "1.0.0"))
                    .build();
        } catch (RuntimeException failure) {
            throw new UpstreamCallException("本机 MCP 客户端创建失败", failure);
        }
    }

    private void closeClient(McpSyncClient client) {
        try {
            client.closeGracefully();
        } catch (RuntimeException failure) {
            LOGGER.warn("关闭 MCP 客户端失败，异常类型：{}", failure.getClass().getName());
        }
    }

    @PreDestroy
    @EventListener(ContextClosedEvent.class)
    synchronized void close() {
        sessions.values().forEach(session -> closeClient(session.client()));
        sessions.clear();
    }

    private record Session(McpSyncClient client, List<McpSchema.Tool> tools, List<RemoteTool> callbacks) {
    }

    public record RemoteTool(String server, SyncMcpToolCallback callback) {
    }
}
