package com.example.mcp.properties;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 绑定并校验本机 MCP 服务配置。禁用的服务也参与名称和端点唯一性检查。
 *
 * @param enabled 全局服务开关，默认开启
 * @param servers 服务 ID 与配置的对应关系，未配置时使用空表
 */
@ConfigurationProperties("mercury.mcp")
public record McpServerProperties(@DefaultValue("true") boolean enabled, Map<String, Server> servers) {
    private static final Pattern ENDPOINT_PATTERN = Pattern.compile("(/[A-Za-z0-9._~-]+)+");

    /**
     * 在注册服务前检查配置，异常消息包含出错的配置路径。
     *
     * @param enabled 全局服务开关
     * @param servers 按服务 ID 索引的配置
     * @throws IllegalArgumentException 服务标识、名称、版本或端点不符合要求
     */
    public McpServerProperties {
        servers = servers == null ? Map.of() : servers;
        Set<String> names = new HashSet<String>();
        Set<String> endpoints = new HashSet<String>();
        servers.forEach((id, server) -> {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("mercury.mcp.servers 服务 ID 不能为空");
            }
            String prefix = "mercury.mcp.servers." + id + ": ";
            if (server.name() == null || server.name().isBlank() || server.version() == null
                    || server.version().isBlank()) {
                throw new IllegalArgumentException(prefix + "name 和 version 不能为空");
            }
            if (!names.add(server.name())) {
                throw new IllegalArgumentException(prefix + "服务名称重复 " + server.name());
            }
            String path = server.endpoint();
            if (!isValidEndpoint(path)) {
                throw new IllegalArgumentException(prefix + "endpoint 格式错误，需使用 / 开头的固定路径: " + path);
            }
            if (!endpoints.add(path)) {
                throw new IllegalArgumentException(prefix + "endpoint 重复 " + path);
            }
        });
    }

    private static boolean isValidEndpoint(String path) {
        if (path == null || !ENDPOINT_PATTERN.matcher(path).matches()) {
            return false;
        }
        // 补齐末尾分隔符，使最后一段也能参与检查，同时允许路径名中包含普通点号。
        String delimitedPath = path + "/";
        return !delimitedPath.contains("/./") && !delimitedPath.contains("/../");
    }

    /**
     * 单个服务在 MCP 握手和路由注册时使用的配置。
     *
     * @param enabled 服务开关，只有全局开关同时开启时才会注册
     * @param name 客户端握手时获取的服务名称
     * @param version 客户端握手时获取的服务版本
     * @param endpoint 以斜杠开头的固定 HTTP 路径
     */
    public record Server(boolean enabled, String name, String version, String endpoint) {
    }
}
