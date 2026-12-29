package com.example.mcp.registry;

import java.util.Map;

import com.example.mcp.config.McpServerConfig;
import com.example.mcp.properties.McpServerProperties;
import fixtures.ToolFixtures.BlankId;
import fixtures.ToolFixtures.DuplicateTools;
import fixtures.ToolFixtures.EmptyTools;
import fixtures.ToolFixtures.OtherGroup;
import fixtures.ToolFixtures.OtherTools;
import fixtures.ToolFixtures.Prefix;
import fixtures.ToolFixtures.QueryTools;
import fixtures.ToolFixtures.SameGroup;
import fixtures.ToolFixtures.UnknownId;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 在独立的 Spring 上下文中验证启动期校验、同组多类注册和代理调用。
 */
class McpServerRegistryTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(McpServerConfig.class)
            .withPropertyValues(
                    "mercury.mcp.servers.order.enabled=false",
                    "mercury.mcp.servers.order.name=order",
                    "mercury.mcp.servers.order.version=1",
                    "mercury.mcp.servers.order.endpoint=/order",
                    "mercury.mcp.servers.math.enabled=true",
                    "mercury.mcp.servers.math.name=math",
                    "mercury.mcp.servers.math.version=1",
                    "mercury.mcp.servers.math.endpoint=/mcp",
                    "mercury.mcp.servers.text.enabled=true",
                    "mercury.mcp.servers.text.name=text",
                    "mercury.mcp.servers.text.version=1",
                    "mercury.mcp.servers.text.endpoint=/text");

    /**
     * 每次只覆盖一个字段，检查启动失败时是否指出配置错误的具体原因。
     */
    @ParameterizedTest
    @CsvSource({
            "name=math, 服务名称重复",
            "endpoint=/mcp, endpoint 重复",
            "endpoint=relative, endpoint 格式错误",
            "endpoint=/a//b, endpoint 格式错误",
            "endpoint=/a/../b, endpoint 格式错误",
            "endpoint=/mcp/{id}, endpoint 格式错误",
            "endpoint=/mcp?x=1, endpoint 格式错误"
    })
    void invalidSettingsFailStartup(String override, String error) {
        runner.withPropertyValues("mercury.mcp.servers.text." + override).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining(error);
        });
    }

    /**
     * 允许为未启用的服务预留配置，启用后必须能发现对应工具。
     */
    @Test
    void onlyEnabledServicesRequireTools() {
        var extra = runner.withPropertyValues(
                "mercury.mcp.servers.extra.name=extra",
                "mercury.mcp.servers.extra.version=1",
                "mercury.mcp.servers.extra.endpoint=/extra");
        extra.withPropertyValues("mercury.mcp.servers.extra.enabled=false")
                .run(context -> assertThat(context).hasNotFailed());
        extra.withPropertyValues("mercury.mcp.servers.extra.enabled=true").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("extra 已启用，但缺少工具映射");
        });
    }

    /**
     * 防止全空白 ID 绕过工具分组校验。
     */
    @Test
    void blankConfigurationIdFails() {
        var config = new McpServerProperties.Server(true, "example", "1", "/example");
        assertThatThrownBy(() -> new McpServerProperties(true, Map.of(" ", config)))
                .hasMessageContaining("服务 ID 不能为空");
    }

    /**
     * 覆盖类内、组内和跨服务三种工具重名情况。
     */
    @Test
    void duplicateToolNameIdentifiesServerAndTool() {
        reject(DuplicateTools.class, "math", "duplicate");
        reject(SameGroup.class, "MathMcpTools", "add");
        reject(OtherGroup.class, "math/", "text/");
    }

    /**
     * 检查异常中是否包含有问题的工具类，便于开发者定位错误注解。
     */
    @Test
    void invalidAnnotationsIdentifyClass() {
        reject(EmptyTools.class, "EmptyTools", "@Tool");
        reject(BlankId.class, "BlankId", "ID 不能为空");
        reject(UnknownId.class, "UnknownId", "mercury.mcp.servers.missing");
    }

    private void reject(Class<?> type, String first, String second) {
        runner.withUserConfiguration(type).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining(first).hasStackTraceContaining(second);
        });
    }

    /**
     * 使用两类 Spring 代理执行同一个工具，并通过返回值检查依赖注入和拦截器。
     *
     * @param classProxy 为 true 时使用类代理，否则使用 JDK 接口代理
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void multipleBeansUseInjectedServiceAndProxy(boolean classProxy) {
        runner.withUserConfiguration(Prefix.class, QueryTools.class, OtherTools.class)
                .withPropertyValues("mercury.mcp.servers.extra.name=extra", "mercury.mcp.servers.extra.version=1",
                        "mercury.mcp.servers.extra.endpoint=/extra", "mercury.mcp.servers.extra.enabled=true")
                .withBean(BeanPostProcessor.class, () -> new BeanPostProcessor() {
                    @Override
                    public Object postProcessAfterInitialization(Object bean, String name) {
                        if (!(bean instanceof QueryTools)) {
                            return bean;
                        }
                        var proxy = new ProxyFactory(bean);
                        proxy.setProxyTargetClass(classProxy);
                        proxy.addAdvice((MethodInterceptor) call -> "advised-" + call.proceed());
                        return proxy.getProxy();
                    }
                }).run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.containsBean("extra")).isFalse();
                    var groups = McpToolGroupResolver.resolve(context, context.getBean(McpServerProperties.class));
                    var extra = groups.get("extra");
                    assertThat(extra.classes()).containsExactlyInAnyOrder("QueryTools", "OtherTools");
                    assertThat(extra.callbacks()).extracting(t -> t.getToolDefinition().name())
                            .containsExactlyInAnyOrder("query", "other");
                    var query = extra.callbacks().stream().filter(t -> t.getToolDefinition().name().equals("query"))
                            .findFirst().orElseThrow();
                    assertThat(query.call("{\"key\":\"abc\"}")).contains("advised-injected-abc");
                    assertThat(context.getBean(McpServerRegistry.class).endpoint("extra")).contains("/extra");
                });
    }
}
