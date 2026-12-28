package com.example.mcp.registry;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.mcp.annotation.McpServerGroup;
import com.example.mcp.properties.McpServerProperties;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.ai.tool.method.MethodToolCallback;
import org.springframework.ai.tool.support.ToolDefinitions;
import org.springframework.ai.tool.support.ToolUtils;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ReflectionUtils;

/** 仅查询带分组注解的 Bean。所有校验在创建第一个 Transport 之前完成。 */
public final class McpToolGroupResolver {
    private McpToolGroupResolver() {
    }

    public record Group(List<String> classes, List<ToolCallback> callbacks) {
    }

    public static Map<String, Group> resolve(ListableBeanFactory beans, McpServerProperties properties) {
        var groups = new LinkedHashMap<String, Group>();
        var owners = new HashMap<String, String>();
        for (String beanName : beans.getBeanNamesForAnnotation(McpServerGroup.class)) {
            var group = beans.findAnnotationOnBean(beanName, McpServerGroup.class, false);
            String id = group.value();
            if (id.isBlank() || !properties.servers().containsKey(id)) {
                String reason = id.isBlank() ? "服务 ID 不能为空" : "未配置 mercury.mcp.servers." + id;
                throw new IllegalArgumentException(beanName + " (" + beans.getType(beanName) + "): " + reason);
            }
            if (!properties.enabled() || !properties.servers().get(id).enabled()) {
                continue;
            }
            Object bean = beans.getBean(beanName);
            Class<?> type = AopUtils.getTargetClass(bean);
            var methods = MethodIntrospector.selectMethods(type, (ReflectionUtils.MethodFilter) method ->
                    Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())
                            && AnnotatedElementUtils.hasAnnotation(method, Tool.class));
            if (methods.isEmpty()) {
                throw new IllegalArgumentException(type.getName() + " 缺少有效的 public 实例 @Tool 方法");
            }
            Group target = groups.computeIfAbsent(id, key -> new Group(new ArrayList<>(), new ArrayList<>()));
            target.classes().add(type.getSimpleName());
            for (Method method : methods) {
                var definition = ToolDefinitions.from(method);
                // 使用客户端实际展示给模型的名称校验，避免格式化后发生歧义。
                String name = McpToolUtils.format(definition.name());
                String owner = id + "/" + type.getName() + "." + method.getName();
                String previous = owners.putIfAbsent(name, owner);
                if (name.isBlank() || previous != null) {
                    throw new IllegalArgumentException("MCP 工具名称为空或冲突 [" + name + "]: " + previous + " / " + owner);
                }
                // 从目标方法提取参数契约，通过代理可调用的方法执行，保留 Spring 拦截器。
                target.callbacks().add(MethodToolCallback.builder()
                        .toolDefinition(definition)
                        .toolMetadata(ToolMetadata.from(method))
                        .toolCallResultConverter(ToolUtils.getToolCallResultConverter(method))
                        .toolMethod(AopUtils.selectInvocableMethod(method, bean.getClass()))
                        .toolObject(bean)
                        .build());
            }
        }
        properties.servers().forEach((id, server) -> {
            if (properties.enabled() && server.enabled() && !groups.containsKey(id)) {
                throw new IllegalArgumentException("mercury.mcp.servers." + id + " 已启用，但缺少工具映射 @McpServerGroup");
            }
        });
        return groups;
    }
}
