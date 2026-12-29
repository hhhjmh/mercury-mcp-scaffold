package com.example.mcp.registry;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.mcp.properties.McpServerProperties;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.WebMvcStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * 管理本机 MCP 服务、HTTP 路由和关闭流程。
 *
 * <p>每个启用的服务独占传输层及会话。服务实例和工具类名均按配置 ID 索引。
 */
public final class McpServerRegistry implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(McpServerRegistry.class);
    private final McpServerProperties properties;
    private final Map<String, List<String>> toolClasses = new LinkedHashMap<>();
    private final Map<String, McpSyncServer> servers = new LinkedHashMap<>();
    // 所有服务均关闭时，不匹配任何请求，让 Spring MVC 继续查找其他路由。
    private RouterFunction<ServerResponse> routes = request -> Optional.empty();

    /**
     * 按配置创建已启用的服务。构造中途失败时，释放此前已创建的实例。
     *
     * @param properties 全局开关及各服务的协议配置
     * @param toolsById 已完成工具校验的分组
     * @throws IllegalStateException 服务注册失败
     */
    public McpServerRegistry(McpServerProperties properties, Map<String, McpToolGroupResolver.Group> toolsById) {
        this.properties = properties;
        if (!properties.enabled()) {
            return;
        }
        try {
            properties.servers().forEach((id, config) -> {
                if (config.enabled()) {
                    register(id, config, toolsById.get(id));
                }
            });
        } catch (RuntimeException failure) {
            // 构造失败时 Spring 尚未接管该 Bean。
            close();
            throw failure;
        }
    }

    private void register(String id, McpServerProperties.Server config, McpToolGroupResolver.Group group) {
        WebMvcStreamableServerTransportProvider transport = WebMvcStreamableServerTransportProvider.builder()
                .mcpEndpoint(config.endpoint())
                .build();
        try {
            McpSyncServer server = McpServer.sync(transport)
                    .serverInfo(new McpSchema.Implementation(config.name(), config.version()))
                    // 工具集在启动时确定，无需向客户端广播工具列表变更。
                    .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                    .tools(McpToolUtils.toSyncToolSpecification(group.callbacks()))
                    .build();
            servers.put(id, server);
            toolClasses.put(id, List.copyOf(group.classes()));
        } catch (RuntimeException failure) {
            // 保留首次注册异常，清理失败的信息附加在原异常上。
            try {
                transport.closeGracefully().block();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw new IllegalStateException("MCP 服务 " + id + " 注册失败: " + failure.getMessage(), failure);
        }
        routes = routes.and(transport.getRouterFunction());
    }

    /**
     * 获取供 WebMVC 注册的组合路由。
     *
     * @return 各服务传输层提供的 HTTP 路由
     */
    public RouterFunction<ServerResponse> routes() {
        return routes;
    }

    /**
     * 按配置 ID 查询已启动的服务。
     *
     * @param id 服务配置 ID
     * @return 对应的端点，未启动时返回空值
     */
    public Optional<String> endpoint(String id) {
        return servers.containsKey(id) ? Optional.of(properties.servers().get(id).endpoint()) : Optional.empty();
    }

    /**
     * 获取聊天客户端应当连接的服务路径。
     *
     * @return 按注册顺序排列的已启动服务端点
     */
    public List<String> activeEndpoints() {
        return servers.keySet().stream().map(id -> properties.servers().get(id).endpoint()).toList();
    }

    /**
     * 应用就绪后输出注册结果。工具名直接取自 SDK 服务实例，统计范围仅包含已启动服务。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void logServers() {
        StringBuilder summary = new StringBuilder("========== Mercury MCP Servers ==========\n\n");
        int totalTools = 0;
        for (Map.Entry<String, McpServerProperties.Server> entry : properties.servers().entrySet()) {
            McpSyncServer server = servers.get(entry.getKey());
            McpServerProperties.Server config = entry.getValue();
            if (server == null) {
                summary.append("[DISABLED] ").append(config.name()).append("\n\n");
                continue;
            }
            List<String> names = server.listTools().stream().map(McpSchema.Tool::name).toList();
            totalTools += names.size();
            summary.append("[STARTED] ").append(server.getServerInfo().name())
                    .append("\nEndpoint: ").append(config.endpoint())
                    .append("\nTool Classes: ").append(String.join(", ", toolClasses.get(entry.getKey())))
                    .append("\nTools: ").append(names).append("\n\n");
        }
        int configured = properties.servers().size();
        summary.append("Total Configured: ").append(configured)
                .append("\nTotal Started: ").append(servers.size())
                .append("\nTotal Disabled: ").append(configured - servers.size())
                .append("\nTotal Tools: ").append(totalTools)
                .append("\n\n=========================================");
        LOGGER.info("\n{}", summary);
    }

    /**
     * 尝试关闭每一个服务，单个实例关闭失败时继续清理其他实例。
     */
    @Override
    public void close() {
        servers.forEach((id, server) -> {
            try {
                server.closeGracefully();
            } catch (RuntimeException failure) {
                LOGGER.warn("关闭 MCP 服务 {} 失败", id, failure);
            }
        });
        servers.clear();
    }
}
