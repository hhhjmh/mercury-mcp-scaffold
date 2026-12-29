package com.example.mcp.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 指定工具类所属的 MCP 服务。同一服务可以由多个 Spring Bean 共同提供工具。
 *
 * <p>由 {@link com.example.mcp.config.McpServerConfig} 的组件扫描过滤器发现，
 * 业务类无需额外声明 {@code @Component}。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface McpServerGroup {
    /**
     * 指定 {@code mercury.mcp.servers} 下的配置键，例如 {@code math}。
     *
     * @return 非空服务 ID，与 Bean 名和协议中的服务名称相互独立
     */
    String value();
}
