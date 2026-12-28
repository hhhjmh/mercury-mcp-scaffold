package com.example.mcp.integration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.List;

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

/** 使用真实 HTTP 请求验证路由和会话；每组配置独立启动，端口由系统分配。 */
class McpLifecycleTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String INIT = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",
             "capabilities":{},"clientInfo":{"name":"lifecycle-test","version":"1.0"}}}
            """;
    private static final String LIST = """
            {"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
            """;
    private String base;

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
            base = "http://127.0.0.1:" + port;
            registry = context.getBean(McpServerRegistry.class);
            assertThat(registry.endpoint("math").isPresent()).isEqualTo(global && math);
            assertThat(registry.endpoint("text").isPresent()).isEqualTo(global && text);
            assertThat(send("/mcp/order", null, INIT).statusCode()).isEqualTo(404);
            if (!path.equals("/mcp")) {
                assertThat(send("/mcp", null, INIT).statusCode()).isEqualTo(404);
            }
            if (global && math) {
                String first = connect(path, "math-mcp-server");
                String second = connect(path, "math-mcp-server");
                assertThat(first).isNotEqualTo(second);
                release(path, first);
                assertThat(send(path, first, LIST).statusCode()).isEqualTo(404);
                call(path, second, "add", Map.of("a", 12, "b", 8), "20.0");
                release(path, second);

                // 所有会话释放后，仍能在同一进程中建立新会话。
                String fresh = connect(path, "math-mcp-server");
                call(path, fresh, "subtract", Map.of("a", 12, "b", 8), "4.0");
                call(path, fresh, "multiply", Map.of("a", 12, "b", 8), "96.0");
                call(path, fresh, "divide", Map.of("a", 100, "b", 4), "25.0");
                if (text) {
                    assertThat(send("/mcp/text", fresh, LIST).statusCode()).isEqualTo(404);
                    rejectTool(path, fresh, "uppercase", Map.of("text", "test"));
                }
                release(path, fresh);
                assertThat(JSON.readTree(send("/api/mcp/tools", null, null).body())).hasSize(4);
            } else {
                assertThat(send(path, null, INIT).statusCode()).isEqualTo(404);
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
                String session = connect("/mcp/text", "text-mcp-server");
                call("/mcp/text", session, "uppercase", Map.of("text", "Mercury"), "MERCURY");
                rejectTool("/mcp/text", session, "add", Map.of("a", 1, "b", 2));
                if (math) {
                    assertThat(send(path, session, LIST).statusCode()).isEqualTo(404);
                }
                release("/mcp/text", session);
            } else {
                assertThat(send("/mcp/text", null, INIT).statusCode()).isEqualTo(404);
            }
        }
        assertThat(registry.endpoint("math")).isEmpty();
        assertThat(registry.endpoint("text")).isEmpty();
    }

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
            base = "http://127.0.0.1:" + ((WebServerApplicationContext) context).getWebServer().getPort();
            client = context.getBean(McpClientConfig.class);
            registry = context.getBean(McpServerRegistry.class);
            var tools = client.chatTools();
            assertThat(tools).hasSize(count);
            assertThat(tools.stream().filter(t -> t.server().equals("order-mcp-server"))
                    .map(t -> t.callback().getOriginalToolName()).toList())
                    .containsExactlyInAnyOrderElementsOf(order ? List.of("get_order_status", "get_order_amount") : List.of());
            assertThat(tools.stream().filter(t -> t.server().equals("math-mcp-server")).count()).isEqualTo(math ? 4 : 0);
            assertThat(tools.stream().filter(t -> t.server().equals("text-mcp-server")).count()).isEqualTo(text ? 1 : 0);
            assertThat((Map<?, ?>) ReflectionTestUtils.getField(client, "sessions"))
                    .hasSize(registry.activeEndpoints().size());
            String endpoint = "/mcp/order";
            if (order) {
                String session = connect(endpoint, "order-mcp-server");
                call(endpoint, session, "get_order_amount", Map.of("orderId", "ORDER-003"), "399.0");
                var error = invoke(endpoint, session, "get_order_status", Map.of("orderId", "ORDER-404"));
                assertThat(error.at("/result/isError").asBoolean()).isTrue();
                assertThat(error.at("/result/content/0/text").asText()).contains("订单不存在");
                rejectTool(endpoint, session, "uppercase", Map.of("text", "x"));
                if (math && text) {
                    for (String other : List.of("/mcp", "/mcp/text")) {
                        assertThat(send(other, session, LIST).statusCode()).isEqualTo(404);
                    }
                }
                release(endpoint, session);
            } else {
                assertThat(send(endpoint, null, INIT).statusCode()).isEqualTo(404);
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
        var response = send(path, null, INIT);
        assertThat(rpc(response).at("/result/serverInfo/name").asText()).isEqualTo(name);
        String session = response.headers().firstValue("Mcp-Session-Id").orElseThrow();
        assertThat(send(path, session, """
                {"jsonrpc":"2.0","method":"notifications/initialized","params":{}}
                """).statusCode()).isEqualTo(202);
        assertThat(rpc(send(path, session, LIST)).at("/result/tools")).isNotEmpty();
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
        String data = response.body().lines().filter(line -> line.startsWith("data:"))
                .map(line -> line.substring(5)).findFirst().orElse(response.body());
        return JSON.readTree(data);
    }

    private HttpResponse<String> send(String path, String session, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(8))
                .header("Accept", "application/json, text/event-stream");
        if (session != null) {
            request.header("Mcp-Session-Id", session).header("MCP-Protocol-Version", "2025-06-18");
        }
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        } else if (session != null) {
            request.DELETE();
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
