package com.example.mcp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * MCP 演示应用入口，在同一进程启动工具服务端、延迟连接的客户端和问答接口。
 */
@SpringBootApplication
public class McpDemoApplication {
    /**
     * 启动 Spring Boot 应用。
     *
     * @param args 命令行启动参数
     */
    public static void main(String[] args) {
        SpringApplication.run(McpDemoApplication.class, args);
    }
}
