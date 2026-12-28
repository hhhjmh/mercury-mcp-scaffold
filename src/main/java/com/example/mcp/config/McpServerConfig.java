package com.example.mcp.config;

import com.example.mcp.tool.MathMcpTools;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 将本地运算方法交给官方 MCP Server 自动配置导出，供 MCP Client 通过 HTTP 访问。
 */
@Configuration(proxyBeanMethods = false)
public class McpServerConfig {
    /**
     * 创建服务端工具提供器，不包含客户端发现的远程工具。
     *
     * @param tools 四则运算工具实例
     * @return 官方服务端自动配置使用的工具提供器
     */
    @Bean
    ToolCallbackProvider mathToolCallbackProvider(MathMcpTools tools) {
        return MethodToolCallbackProvider.builder().toolObjects(tools).build();
    }
}
