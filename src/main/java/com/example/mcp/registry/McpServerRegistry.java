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

/** 每个启用的服务独占传输层和会话。Spring 管理注册表的创建与关闭。 */
public final class McpServerRegistry implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(McpServerRegistry.class);
    private final McpServerProperties properties;
    private final Map<String, List<String>> toolClasses = new LinkedHashMap<>();
    private final Map<String, McpSyncServer> servers = new LinkedHashMap<>();
    private RouterFunction<ServerResponse> routes = request -> Optional.empty();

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
        var transport = WebMvcStreamableServerTransportProvider.builder().mcpEndpoint(config.endpoint()).build();
        try {
            var server = McpServer.sync(transport)
                    .serverInfo(new McpSchema.Implementation(config.name(), config.version()))
                    .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                    .tools(McpToolUtils.toSyncToolSpecification(group.callbacks()))
                    .build();
            servers.put(id, server);
            toolClasses.put(id, List.copyOf(group.classes()));
        } catch (RuntimeException failure) {
            transport.closeGracefully().block();
            throw new IllegalStateException("MCP 服务 " + id + " 注册失败: " + failure.getMessage(), failure);
        }
        routes = routes.and(transport.getRouterFunction());
    }

    public RouterFunction<ServerResponse> routes() {
        return routes;
    }

    public Optional<String> endpoint(String id) {
        return servers.containsKey(id) ? Optional.of(properties.servers().get(id).endpoint()) : Optional.empty();
    }

    public List<String> activeEndpoints() {
        return servers.keySet().stream().map(id -> properties.servers().get(id).endpoint()).toList();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logServers() {
        var summary = new StringBuilder("========== Mercury MCP Servers ==========\n\n");
        int totalTools = 0;
        for (var entry : properties.servers().entrySet()) {
            var server = servers.get(entry.getKey());
            var config = entry.getValue();
            if (server == null) {
                summary.append("[DISABLED] ").append(config.name()).append("\n\n");
                continue;
            }
            var names = server.listTools().stream().map(McpSchema.Tool::name).toList();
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
