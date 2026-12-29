package com.example.mcp.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

/**
 * 装配聊天客户端，按 HTTP 端点延迟创建独立的 MCP 会话。
 *
 * <p>工具发现和执行使用同一个客户端。会话的创建、查询和关闭共用实例锁，
 * 避免并发请求重复握手。
 */
@Configuration(proxyBeanMethods = false)
public class McpClientConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(McpClientConfig.class);
    private static final String MATH_SERVER_ID = "math";
    private static final String DEFAULT_SERVER_PORT = "8080";
    private static final String CLIENT_NAME = "mercury-chat-client";
    private static final String CLIENT_VERSION = "1.0.0";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final Environment environment;
    private final McpServerRegistry registry;
    private final Map<String, Session> sessions = new LinkedHashMap<>();

    /**
     * @param environment 提供应用实际监听端口的运行环境
     * @param registry 本机已启动的 MCP 服务注册表
     */
    public McpClientConfig(Environment environment, McpServerRegistry registry) {
        this.environment = environment;
        this.registry = registry;
    }

    /**
     * 创建模型客户端，工具在每次聊天请求中单独绑定。
     *
     * @param builder Spring AI 配置的客户端构建器
     * @return 问答服务复用的模型客户端
     */
    @Bean
    ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();
    }

    /**
     * 兼容原有 {@code GET /api/mcp/tools} 接口，仅查询数学服务。
     *
     * @return 数学服务通过 {@code tools/list} 返回的工具定义
     * @throws McpServerDisabledException 数学服务未启用
     * @throws UpstreamCallException 建立会话或发现工具失败
     */
    public synchronized List<McpSchema.Tool> mathTools() {
        String endpoint = registry.endpoint(MATH_SERVER_ID)
                .orElseThrow(() -> new McpServerDisabledException("数学 MCP 服务（math）未启用"));
        return sessions.computeIfAbsent(endpoint, this::connect).tools();
    }

    /**
     * 汇总已启动服务的工具，供模型选择。保留每个工具对应的服务名和调用客户端。
     *
     * @return 当前可用的远程工具列表
     * @throws McpServerDisabledException 没有可供模型调用的工具
     * @throws UpstreamCallException 工具发现失败或模型侧名称冲突
     */
    public synchronized List<RemoteTool> chatTools() {
        List<RemoteTool> available = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (String endpoint : registry.activeEndpoints()) {
            Session session = sessions.computeIfAbsent(endpoint, this::connect);
            for (RemoteTool tool : session.callbacks()) {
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

    /**
     * 完成握手和工具发现后才缓存会话，初始化失败时允许下次请求重新连接。
     *
     * @param endpoint 从注册表取得的服务路径
     * @return 已绑定工具回调的会话
     * @throws UpstreamCallException 初始化握手或工具发现失败
     */
    private Session connect(String endpoint) {
        McpSyncClient client = createClient(endpoint);
        String operation = "初始化握手";
        try {
            String server = client.initialize().serverInfo().name();
            operation = "工具发现";
            List<McpSchema.Tool> tools = List.copyOf(client.listTools().tools());
            List<RemoteTool> callbacks = tools.stream()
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
        // 测试可使用随机端口，优先读取容器实际绑定的端口。
        String port = environment.getProperty("local.server.port",
                environment.getProperty("server.port", DEFAULT_SERVER_PORT));
        try {
            HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                    .builder("http://localhost:" + port)
                    .endpoint(endpoint)
                    .connectTimeout(CONNECT_TIMEOUT)
                    .build();
            return McpClient.sync(transport)
                    .requestTimeout(REQUEST_TIMEOUT)
                    .clientInfo(new McpSchema.Implementation(CLIENT_NAME, CLIENT_VERSION))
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

    /**
     * 在本机 Web 服务停机前释放会话。销毁回调再次执行时，缓存已经清空。
     */
    @PreDestroy
    @EventListener(ContextClosedEvent.class)
    synchronized void close() {
        sessions.values().forEach(session -> closeClient(session.client()));
        sessions.clear();
    }

    /**
     * 同一次握手与工具发现获得的客户端、原始工具定义和模型回调。
     *
     * @param client 独占当前连接的 MCP 客户端
     * @param tools 服务端返回的工具定义
     * @param callbacks 与该客户端绑定的远程工具
     */
    private record Session(McpSyncClient client, List<McpSchema.Tool> tools, List<RemoteTool> callbacks) {
    }

    /**
     * 关联远程回调和握手返回的真实服务名称，供调用记录追踪来源。
     *
     * @param server MCP 服务名称
     * @param callback 通过原会话执行工具的同步回调
     */
    public record RemoteTool(String server, SyncMcpToolCallback callback) {
    }
}
