package com.example.mcp;

import java.util.Map;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 启动 MCP 演示应用。服务端随容器启动，客户端在首次查询工具或聊天时建立连接。
 */
@SpringBootApplication
public class McpDemoApplication {
    /**
     * 启动 Spring Boot 应用。
     *
     * @param args 命令行启动参数
     */
    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(McpDemoApplication.class);
        // 由注册表统一创建服务，避免 Spring AI 自动装配额外的默认端点或重复扫描工具。
        app.setDefaultProperties(Map.of(
                "spring.ai.mcp.server.enabled", "false",
                "spring.ai.mcp.server.annotation-scanner.enabled", "false"));
        app.run(args);
    }
}
