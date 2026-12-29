package com.example.mcp.integration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.example.mcp.McpDemoApplication;
import com.example.mcp.config.McpClientConfig;
import com.example.mcp.registry.McpServerRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 每组开关配置独立启动一个随机端口的应用，使用真实 HTTP 请求验证路由、会话隔离与关闭。
 */
class McpLifecycleTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(8);
    private static final String SSE_DATA_PREFIX = "data:";
    private static final String MATH_ENDPOINT = "/mcp";
    private static final String TEXT_ENDPOINT = "/mcp/text";
    private static final String ORDER_ENDPOINT = "/mcp/order";
    private static final String INITIALIZE_REQUEST = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",
             "capabilities":{},"clientInfo":{"name":"lifecycle-test","version":"1.0"}}}
            """;
    private static final String LIST_TOOLS_REQUEST = """
            {"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
            """;
    private String baseUrl;

    /**
     * 固定关闭订单服务，分别验证原有双服务的开关组合、路径迁移和客户端重新握手。
     */
    @ParameterizedTest(name = "global={0}, math={1}, text={2}, math endpoint={3}")
    @CsvSource({
            "true,  true,  true,  /mcp",
            "true,  true,  false, /mcp",
            "true,  false, true,  /mcp",
            "true,  false, false, /mcp",
            "false, true,  true,  /mcp",
            "true,  true,  true,  /custom/math"
    })
    void configuredServices(boolean global, boolean math, boolean text, String path) throws Exception {
        McpServerRegistry registry;
        try (var context = SpringApplication.from(McpDemoApplication::main).run(
                "--server.address=127.0.0.1", "--server.port=0",
                "--mercury.mcp.enabled=" + global,
                "--mercury.mcp.servers.order.enabled=false",
                "--mercury.mcp.servers.math.enabled=" + math,
                "--mercury.mcp.servers.text.enabled=" + text,
                "--mercury.mcp.servers.math.endpoint=" + path).getApplicationContext()) {
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            baseUrl = "http://127.0.0.1:" + port;
            registry = context.getBean(McpServerRegistry.class);
            assertThat(registry.endpoint("math").isPresent()).isEqualTo(global && math);
            assertThat(registry.endpoint("text").isPresent()).isEqualTo(global && text);
            assertThat(send(ORDER_ENDPOINT, null, INITIALIZE_REQUEST).statusCode()).isEqualTo(404);
            if (!MATH_ENDPOINT.equals(path)) {
                assertThat(send(MATH_ENDPOINT, null, INITIALIZE_REQUEST).statusCode()).isEqualTo(404);
            }
            if (global && math) {
                String first = connect(path, "math-mcp-server");
                String second = connect(path, "math-mcp-server");
                assertThat(first).isNotEqualTo(second);
                release(path, first);
                assertThat(send(path, first, LIST_TOOLS_REQUEST).statusCode()).isEqualTo(404);
                call(path, second, "add", Map.of("a", 12, "b", 8), "20.0");
                release(path, second);

                // 所有会话释放后，仍能在同一进程中建立新会话。
                String fresh = connect(path, "math-mcp-server");
                call(path, fresh, "subtract", Map.of("a", 12, "b", 8), "4.0");
                call(path, fresh, "multiply", Map.of("a", 12, "b", 8), "96.0");
                call(path, fresh, "divide", Map.of("a", 100, "b", 4), "25.0");
                if (text) {
                    assertThat(send(TEXT_ENDPOINT, fresh, LIST_TOOLS_REQUEST).statusCode()).isEqualTo(404);
                    rejectTool(path, fresh, "uppercase", Map.of("text", "test"));
                }
                release(path, fresh);
                assertThat(JSON.readTree(send("/api/mcp/tools", null, null).body())).hasSize(4);
            } else {
                assertThat(send(path, null, INITIALIZE_REQUEST).statusCode()).isEqualTo(404);
                assertDisabled(send("/api/mcp/tools", null, null));
                if (global && text) {
                    assertThat(context.getBean(McpClientConfig.class).chatTools())
                            .extracting(tool -> tool.callback().getOriginalToolName()).containsExactly("uppercase");
                } else {
                    var response = send("/api/chat", null, "{\"message\":\"1+1\"}");
                    assertThat(response.statusCode()).isEqualTo(503);
                    assertThat(response.body()).contains("没有已启用");
                }
            }
            if (global && text) {
                String session = connect(TEXT_ENDPOINT, "text-mcp-server");
                call(TEXT_ENDPOINT, session, "uppercase", Map.of("text", "Mercury"), "MERCURY");
                rejectTool(TEXT_ENDPOINT, session, "add", Map.of("a", 1, "b", 2));
                if (math) {
                    assertThat(send(path, session, LIST_TOOLS_REQUEST).statusCode()).isEqualTo(404);
                }
                release(TEXT_ENDPOINT, session);
            } else {
                assertThat(send(TEXT_ENDPOINT, null, INITIALIZE_REQUEST).statusCode()).isEqualTo(404);
            }
        }
        assertThat(registry.endpoint("math")).isEmpty();
        assertThat(registry.endpoint("text")).isEmpty();
    }

    /**
     * 对照启用的分组和工具来源检查聊天客户端，并验证关闭应用后两侧缓存均已清理。
     */
    @ParameterizedTest(name = "three-service discovery: math={0}, text={1}, order={2}, tools={3}")
    @CsvSource({
            "true, true, true, 7",
            "true, true, false, 5",
            "false, false, true, 2",
            "false, true, true, 3"
    })
    void discoverOnlyActiveTools(boolean math, boolean text, boolean order, int count) throws Exception {
        McpClientConfig client;
        McpServerRegistry registry;
        try (var context = SpringApplication.from(McpDemoApplication::main).run(
                "--server.address=127.0.0.1", "--server.port=0",
                "--mercury.mcp.servers.math.enabled=" + math,
                "--mercury.mcp.servers.text.enabled=" + text,
                "--mercury.mcp.servers.order.enabled=" + order).getApplicationContext()) {
            baseUrl = "http://127.0.0.1:" + ((WebServerApplicationContext) context).getWebServer().getPort();
            client = context.getBean(McpClientConfig.class);
            registry = context.getBean(McpServerRegistry.class);
            var tools = client.chatTools();
            assertThat(tools).hasSize(count);
            List<String> orderTools = order ? List.of("get_order_status", "get_order_amount") : List.of();
            assertThat(tools.stream().filter(t -> t.server().equals("order-mcp-server"))
                    .map(t -> t.callback().getOriginalToolName()).toList())
                    .containsExactlyInAnyOrderElementsOf(orderTools);
            assertThat(tools.stream().filter(t -> t.server().equals("math-mcp-server")).count())
                    .isEqualTo(math ? 4 : 0);
            assertThat(tools.stream().filter(t -> t.server().equals("text-mcp-server")).count())
                    .isEqualTo(text ? 1 : 0);
            assertThat((Map<?, ?>) ReflectionTestUtils.getField(client, "sessions"))
                    .hasSize(registry.activeEndpoints().size());
            String endpoint = ORDER_ENDPOINT;
            if (order) {
                String session = connect(endpoint, "order-mcp-server");
                call(endpoint, session, "get_order_amount", Map.of("orderId", "ORDER-003"), "399.0");
                var error = invoke(endpoint, session, "get_order_status", Map.of("orderId", "ORDER-404"));
                assertThat(error.at("/result/isError").asBoolean()).isTrue();
                assertThat(error.at("/result/content/0/text").asText()).contains("订单不存在");
                rejectTool(endpoint, session, "uppercase", Map.of("text", "x"));
                if (math && text) {
                    for (String other : List.of(MATH_ENDPOINT, TEXT_ENDPOINT)) {
                        assertThat(send(other, session, LIST_TOOLS_REQUEST).statusCode()).isEqualTo(404);
                    }
                }
                release(endpoint, session);
            } else {
                assertThat(send(endpoint, null, INITIALIZE_REQUEST).statusCode()).isEqualTo(404);
            }
        }
        assertThat(ReflectionTestUtils.getField(client, "sessions")).isEqualTo(Map.of());
        assertThat(registry.activeEndpoints()).isEmpty();
    }

    private void assertDisabled(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("math", "未启用");
    }

    private String connect(String path, String name) throws Exception {
        var response = send(path, null, INITIALIZE_REQUEST);
        assertThat(rpc(response).at("/result/serverInfo/name").asText()).isEqualTo(name);
        String session = response.headers().firstValue("Mcp-Session-Id").orElseThrow();
        assertThat(send(path, session, """
                {"jsonrpc":"2.0","method":"notifications/initialized","params":{}}
                """).statusCode()).isEqualTo(202);
        assertThat(rpc(send(path, session, LIST_TOOLS_REQUEST)).at("/result/tools")).isNotEmpty();
        return session;
    }

    private void release(String path, String session) throws Exception {
        assertThat(send(path, session, null).statusCode()).isIn(200, 204);
    }

    private JsonNode invoke(String path, String session, String tool, Map<String, ?> args) throws Exception {
        String body = JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 3, "method", "tools/call",
                "params", Map.of("name", tool, "arguments", args)));
        return rpc(send(path, session, body));
    }

    private void call(String path, String session, String tool, Map<String, ?> args, String expected) throws Exception {
        JsonNode response = invoke(path, session, tool, args);
        assertThat(response.at("/result/isError").asBoolean()).isFalse();
        assertThat(response.at("/result/content/0/text").asText()).isIn(expected, "\"" + expected + "\"");
    }

    private void rejectTool(String path, String session, String tool, Map<String, ?> args) throws Exception {
        JsonNode response = invoke(path, session, tool, args);
        assertThat(response.has("error") || response.at("/result/isError").asBoolean()).isTrue();
    }

    private JsonNode rpc(HttpResponse<String> response) throws IOException {
        assertThat(response.statusCode()).isEqualTo(200);
        // Streamable HTTP 允许返回 SSE 数据帧，也允许直接返回 JSON。
        String data = response.body().lines()
                .filter(line -> line.startsWith(SSE_DATA_PREFIX))
                .map(line -> line.substring(SSE_DATA_PREFIX.length()))
                .findFirst()
                .orElse(response.body());
        return JSON.readTree(data);
    }

    private HttpResponse<String> send(String path, String session, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json, text/event-stream");
        if (session != null) {
            request.header("Mcp-Session-Id", session).header("MCP-Protocol-Version", "2025-06-18");
        }
        // 带请求体时发送 POST，只有会话 ID 时发送 DELETE，其余查询沿用默认 GET。
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        } else if (session != null) {
            request.DELETE();
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
