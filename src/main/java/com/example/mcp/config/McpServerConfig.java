package com.example.mcp.config;

import com.example.mcp.McpDemoApplication;
import com.example.mcp.annotation.McpServerGroup;
import com.example.mcp.properties.McpServerProperties;
import com.example.mcp.registry.McpServerRegistry;
import com.example.mcp.registry.McpToolGroupResolver;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * 装配 MCP 注册表与 WebMVC 路由。
 *
 * <p>Spring 6.2 会将组合注解的 {@code value} 作为组件名。使用独立的注解过滤器，
 * 让同一服务下的多个工具类各自保留默认 Bean 名。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpServerProperties.class)
@ComponentScan(basePackageClasses = McpDemoApplication.class, useDefaultFilters = false,
        includeFilters = @ComponentScan.Filter(McpServerGroup.class))
public class McpServerConfig {
    /**
     * 先校验全部工具分组，再创建服务。容器销毁时统一关闭已注册的服务。
     *
     * @param properties 服务开关、名称和端点配置
     * @param beans 提供已纳入 Spring 管理的工具对象
     * @return 当前应用上下文的服务注册表
     */
    @Bean(destroyMethod = "close")
    McpServerRegistry mcpServerRegistry(McpServerProperties properties, ListableBeanFactory beans) {
        return new McpServerRegistry(properties, McpToolGroupResolver.resolve(beans, properties));
    }

    /**
     * 将所有已启用服务的路由交给 Spring MVC。
     *
     * @param registry 服务注册表
     * @return 不包含已禁用服务的组合路由
     */
    @Bean
    RouterFunction<ServerResponse> mcpRoutes(McpServerRegistry registry) {
        return registry.routes();
    }
}
