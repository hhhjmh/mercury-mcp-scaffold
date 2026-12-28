package com.example.mcp.controller;

import java.util.List;

import com.example.mcp.config.McpClientConfig;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供 MCP 工具列表查询，返回客户端通过真实 tools/list 获得的服务端元数据。
 */
@RestController
public class McpToolController {
    private final McpClientConfig mcpClientConfig;

    /**
     * 注入与问答服务共用的 MCP 客户端配置。
     *
     * @param mcpClientConfig 延迟初始化和工具发现配置
     */
    public McpToolController(McpClientConfig mcpClientConfig) {
        this.mcpClientConfig = mcpClientConfig;
    }

    /**
     * 查询四个运算工具，保留 MCP 返回的名称、描述和输入 Schema。
     *
     * @return 客户端实际发现的工具列表
     * @throws com.example.mcp.exception.UpstreamCallException MCP 握手或发现失败时抛出
     */
    @GetMapping("/api/mcp/tools")
    public List<McpSchema.Tool> tools() {
        return mcpClientConfig.discoveredTools().tools();
    }
}
