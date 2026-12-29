package com.example.mcp.registry;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.mcp.annotation.McpServerGroup;
import com.example.mcp.properties.McpServerProperties;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.ai.tool.method.MethodToolCallback;
import org.springframework.ai.tool.support.ToolDefinitions;
import org.springframework.ai.tool.support.ToolUtils;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ReflectionUtils;

/**
 * 将带有 {@link McpServerGroup} 的 Spring Bean 转换为按服务 ID 分组的工具回调。
 *
 * <p>分组和冲突检查在创建传输层之前完成，避免部分服务已经启动后才发现配置冲突。
 */
public final class McpToolGroupResolver {
    private McpToolGroupResolver() {
    }

    /**
     * 同一服务下所有工具类的注册信息。
     *
     * @param classes 供启动日志展示的目标类简单名称
     * @param callbacks 绑定到 Spring 管理对象的工具回调
     */
    public record Group(List<String> classes, List<ToolCallback> callbacks) {
    }

    /**
     * 按分组注解收集已启用的工具。即使服务已禁用，也要检查分组 ID 是否有效。
     *
     * @param beans 当前应用的 Bean 工厂
     * @param properties MCP 服务配置
     * @return 按服务 ID 索引的工具分组
     * @throws IllegalArgumentException 分组未配置、缺少有效工具或工具名冲突
     * @throws IllegalStateException 无法读取分组注解或代理未暴露工具方法
     */
    public static Map<String, Group> resolve(ListableBeanFactory beans, McpServerProperties properties) {
        Map<String, Group> groups = new LinkedHashMap<>();
        // 所有启用服务共享模型侧的工具名空间，需要在分组之外检查重名。
        Map<String, String> toolOwners = new HashMap<>();
        for (String beanName : beans.getBeanNamesForAnnotation(McpServerGroup.class)) {
            String serverId = resolveServerId(beans, beanName, properties);
            if (!properties.enabled() || !properties.servers().get(serverId).enabled()) {
                continue;
            }
            Group group = groups.computeIfAbsent(serverId, key -> new Group(new ArrayList<>(), new ArrayList<>()));
            collectTools(serverId, beans.getBean(beanName), group, toolOwners);
        }
        properties.servers().forEach((id, server) -> {
            if (properties.enabled() && server.enabled() && !groups.containsKey(id)) {
                throw new IllegalArgumentException("mercury.mcp.servers." + id + " 已启用，但缺少工具映射 @McpServerGroup");
            }
        });
        return groups;
    }

    private static String resolveServerId(ListableBeanFactory beans, String beanName, McpServerProperties properties) {
        // 先读取注解元数据，避免为了判断服务开关而提前创建工具对象。
        McpServerGroup annotation = beans.findAnnotationOnBean(beanName, McpServerGroup.class, false);
        if (annotation == null) {
            throw new IllegalStateException("无法读取工具 Bean 的 @McpServerGroup 注解：" + beanName);
        }
        String id = annotation.value();
        if (id.isBlank() || !properties.servers().containsKey(id)) {
            String reason = id.isBlank() ? "服务 ID 不能为空" : "未配置 mercury.mcp.servers." + id;
            throw new IllegalArgumentException(beanName + " (" + beans.getType(beanName) + "): " + reason);
        }
        return id;
    }

    private static void collectTools(String serverId, Object bean, Group group, Map<String, String> toolOwners) {
        Class<?> targetClass = AopUtils.getTargetClass(bean);
        Set<Method> methods = MethodIntrospector.selectMethods(targetClass, (ReflectionUtils.MethodFilter) method ->
                Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())
                        && AnnotatedElementUtils.hasAnnotation(method, Tool.class));
        if (methods.isEmpty()) {
            throw new IllegalArgumentException(targetClass.getName() + " 缺少有效的 public 实例 @Tool 方法");
        }

        group.classes().add(targetClass.getSimpleName());
        for (Method method : methods) {
            ToolDefinition definition = ToolDefinitions.from(method);
            String owner = serverId + "/" + targetClass.getName() + "." + method.getName();
            checkToolName(definition.name(), owner, toolOwners);
            group.callbacks().add(buildCallback(bean, method, definition));
        }
    }

    private static void checkToolName(String toolName, String owner, Map<String, String> toolOwners) {
        // 例如连字符和下划线可能被转换为相同的模型工具名。
        String name = McpToolUtils.format(toolName);
        if (name.isBlank()) {
            throw new IllegalArgumentException("MCP 工具名称格式化后为空：" + owner);
        }
        String previous = toolOwners.putIfAbsent(name, owner);
        if (previous != null) {
            throw new IllegalArgumentException("MCP 工具名称冲突 [" + name + "]：" + previous + " / " + owner);
        }
    }

    private static ToolCallback buildCallback(Object bean, Method method, ToolDefinition definition) {
        // 参数契约取自目标类，实际调用必须经过代理，确保事务、日志等拦截器仍然生效。
        Method invocableMethod = AopUtils.selectInvocableMethod(method, bean.getClass());
        return MethodToolCallback.builder()
                .toolDefinition(definition)
                .toolMetadata(ToolMetadata.from(method))
                .toolCallResultConverter(ToolUtils.getToolCallResultConverter(method))
                .toolMethod(invocableMethod)
                .toolObject(bean)
                .build();
    }
}
