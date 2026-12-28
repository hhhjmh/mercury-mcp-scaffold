package com.example.mcp.properties;

import java.util.HashSet;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("mercury.mcp")
public record McpServerProperties(@DefaultValue("true") boolean enabled, Map<String, Server> servers) {
    private static final Pattern PATH = Pattern.compile("(/[A-Za-z0-9._~-]+)+");

    public McpServerProperties {
        servers = servers == null ? Map.of() : servers;
        var names = new HashSet<String>();
        var endpoints = new HashSet<String>();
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
            if (path == null || !PATH.matcher(path).matches() || (path + "/").contains("/./")
                    || (path + "/").contains("/../")) {
                throw new IllegalArgumentException(prefix + "endpoint 格式错误，需使用 / 开头的固定路径: " + path);
            }
            if (!endpoints.add(path)) {
                throw new IllegalArgumentException(prefix + "endpoint 重复 " + path);
            }
        });
    }

    public record Server(boolean enabled, String name, String version, String endpoint) {
    }
}
