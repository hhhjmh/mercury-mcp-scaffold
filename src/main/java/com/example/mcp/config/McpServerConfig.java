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

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpServerProperties.class)
// Spring 6.2 会将 @Component 组合注解的 value 用作 Bean 名。同组工具需要独立 Bean 名。
@ComponentScan(basePackageClasses = McpDemoApplication.class, useDefaultFilters = false,
        includeFilters = @ComponentScan.Filter(McpServerGroup.class))
public class McpServerConfig {
    @Bean(destroyMethod = "close")
    McpServerRegistry mcpServerRegistry(McpServerProperties properties, ListableBeanFactory beans) {
        return new McpServerRegistry(properties, McpToolGroupResolver.resolve(beans, properties));
    }

    @Bean
    RouterFunction<ServerResponse> mcpRoutes(McpServerRegistry registry) {
        return registry.routes();
    }
}
