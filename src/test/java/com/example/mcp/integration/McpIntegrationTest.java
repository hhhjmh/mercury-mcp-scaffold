package com.example.mcp.integration;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import com.example.mcp.McpDemoApplication;
import com.example.mcp.config.McpClientConfig;
import com.example.mcp.tool.MathMcpTools;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * 使用真实 WebMVC MCP Server、Client 和 OpenAiChatModel 验证端到端调用。
 * 仅由本地 HTTP 模型替身提供受控响应，不访问外部模型；首个测试检查延迟初始化。
 */
@SpringBootTest(classes = McpDemoApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(McpIntegrationTest.WireCapture.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class McpIntegrationTest {
    private static final int TOOL_COUNT = 4;
    private static final int TOOL_ARGUMENT_COUNT = 2;
    private static final int REQUEST_CACHE_LIMIT = 64 * 1024;
    private static final String MCP_ENDPOINT = "/mcp";
    private static final String TOOLS_API = "/api/mcp/tools";
    private static final String CHAT_API = "/api/chat";
    private static final String MODEL_NAME = "controlled-tool-model";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Queue<String> REPLIES = new ConcurrentLinkedQueue<>();
    private static final List<JsonNode> MODEL_REQUESTS = new CopyOnWriteArrayList<>();
    private static final List<JsonNode> MCP_REQUESTS = new CopyOnWriteArrayList<>();
    private static final List<Exception> STUB_ERRORS = new CopyOnWriteArrayList<>();
    private static final HttpServer MODEL = modelServer();

    private final TestRestTemplate http;
    private final McpClientConfig mcpClientConfig;

    // Spy 由 Spring Test 框架替换并注入，保留真实工具行为以记录参数和调用顺序。
    @MockitoSpyBean
    private MathMcpTools tools;

    /**
     * 由 Spring 测试上下文注入真实 HTTP 客户端和 MCP 配置。
     *
     * @param http 测试 REST 客户端
     * @param mcpClientConfig 与生产代码共用的 MCP 配置
     */
    @Autowired
    McpIntegrationTest(TestRestTemplate http, McpClientConfig mcpClientConfig) {
        this.http = http;
        this.mcpClientConfig = mcpClientConfig;
    }

    /**
     * 覆盖模型地址和凭据，确保每次模型调用都只访问本地受控替身。
     *
     * @param registry 测试上下文动态配置注册表
     */
    @DynamicPropertySource
    static void modelProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.openai.base-url", () -> "http://localhost:" + MODEL.getAddress().getPort());
        registry.add("spring.ai.openai.api-key", () -> "test-key-never-sent-externally");
        registry.add("spring.ai.openai.chat.options.model", () -> MODEL_NAME);
    }

    /**
     * 清理场景级记录；协议记录跨场景保留，以核验首次初始化和连续调用顺序。
     */
    @BeforeEach
    void reset() {
        REPLIES.clear();
        MODEL_REQUESTS.clear();
        STUB_ERRORS.clear();
        clearInvocations(tools);
    }

    /**
     * 替身异常和未消费响应都会使测试失败，避免异步处理异常被遗漏。
     */
    @AfterEach
    void stubWasConsumed() {
        assertThat(STUB_ERRORS).isEmpty();
        assertThat(REPLIES).isEmpty();
    }

    /**
     * 释放测试专用的本地模型监听端口。
     */
    @AfterAll
    static void stopModel() {
        MODEL.stop(0);
    }

    /**
     * 首个场景检查启动未连接自身，并验证真实握手、发现请求和四个工具 Schema。
     */
    @Test
    @Order(1)
    void startupIsLazyAndDiscoveryUsesInitializeAndToolsList() {
        assertThat(ReflectionTestUtils.getField(mcpClientConfig, "client")).isNull();
        ResponseEntity<JsonNode> response = http.getForEntity(TOOLS_API, JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body).isNotNull();
        List<String> names = new ArrayList<>();
        body.forEach(tool -> {
            names.add(tool.path("name").asText());
            assertThat(tool.path("description").asText()).isNotBlank();
            assertThat(tool.at("/inputSchema/properties/a/type").asText()).isEqualTo("number");
            assertThat(tool.at("/inputSchema/properties/b/type").asText()).isEqualTo("number");
            assertThat(tool.at("/inputSchema/required")).hasSize(TOOL_ARGUMENT_COUNT);
        });
        assertThat(names).containsExactlyInAnyOrder("add", "subtract", "multiply", "divide");
        assertThat(MCP_REQUESTS.stream().map(request -> request.path("method").asText()).toList())
                .contains("initialize", "notifications/initialized", "tools/list");
        assertThat(body).isEqualTo(OBJECT_MAPPER.valueToTree(mcpClientConfig.discoveredTools().tools()));
        verifyNoInteractions(tools);
        assertThat(MODEL_REQUESTS).isEmpty();
    }

    /**
     * 验证 divide 请求经过 MCP，且工具结果作为消息交还模型，而非只检查回答数字。
     */
    @Test
    @Order(2)
    void singleToolCallCrossesMcpAndFeedsModelResult() {
        REPLIES.add(toolCall("divide", "{\"a\":100,\"b\":4}"));
        REPLIES.add(answer("计算结果为25"));
        ResponseEntity<JsonNode> response = chat("100除以4等于多少？");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("answer").asText()).contains("25");
        verify(tools).divide(100, 4);
        verifyNoMoreInteractions(tools);
        assertThat(wireToolNames()).endsWith("divide");
        assertThat(MODEL_REQUESTS).hasSize(2);
        assertThat(toolMessages(MODEL_REQUESTS.get(1))).contains("25.0");
        assertThat(MODEL_REQUESTS.get(0).path("tools")).hasSize(TOOL_COUNT);
    }

    /**
     * 同时检查协议请求与服务端执行的 add 到 multiply 顺序及中间结果。
     */
    @Test
    @Order(3)
    void chainedCallsRunAddThenMultiply() {
        REPLIES.add(toolCall("add", "{\"a\":12,\"b\":8}"));
        REPLIES.add(toolCall("multiply", "{\"a\":20,\"b\":3}"));
        REPLIES.add(answer("计算结果为60"));
        ResponseEntity<JsonNode> response = chat("先计算12加8，再把结果乘以3。");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("answer").asText()).contains("60");
        InOrder order = inOrder(tools);
        order.verify(tools).add(12, 8);
        order.verify(tools).multiply(20, 3);
        verifyNoMoreInteractions(tools);
        assertThat(wireToolNames()).endsWith("add", "multiply");
        assertThat(MODEL_REQUESTS).hasSize(3);
        assertThat(toolMessages(MODEL_REQUESTS.get(1))).contains("20.0");
        assertThat(toolMessages(MODEL_REQUESTS.get(2))).contains("60.0");
    }

    /**
     * 除零错误必须经过 MCP 回到模型，且服务仍能继续响应工具查询。
     */
    @Test
    @Order(4)
    void divisionByZeroReturnsErrorAndServerRemainsAvailable() {
        REPLIES.add(toolCall("divide", "{\"a\":10,\"b\":0}"));
        REPLIES.add(answer("无法计算：除数不能为零"));
        ResponseEntity<JsonNode> response = chat("10除以0。");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("answer").asText()).contains("除数不能为零");
        verify(tools).divide(10, 0);
        assertThat(wireToolNames()).endsWith("divide");
        assertThat(MODEL_REQUESTS).hasSize(2);
        assertThat(toolMessages(MODEL_REQUESTS.get(1))).contains("除数不能为零")
                .doesNotContain("Infinity", "NaN");
        assertThat(http.getForEntity(TOOLS_API, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /**
     * 模型直接猜对数字也不能替代工具调用。
     */
    @Test
    @Order(5)
    void modelWithoutToolCallingCannotPassByGuessingCorrectNumber() {
        REPLIES.add(answer("25"));
        ResponseEntity<JsonNode> response = chat("100除以4等于多少？");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(response.getBody().path("error").asText()).contains("模型未执行 Tool Calling");
        verifyNoInteractions(tools);
    }

    /**
     * 空消息在 HTTP 层拒绝，不发送模型请求。
     */
    @Test
    @Order(6)
    void blankInputIsRejectedBeforeModelCall() {
        ResponseEntity<JsonNode> response = chat(" ");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(MODEL_REQUESTS).isEmpty();
    }

    private ResponseEntity<JsonNode> chat(String message) {
        return http.postForEntity(CHAT_API, Map.of("message", message), JsonNode.class);
    }

    private List<String> wireToolNames() {
        return MCP_REQUESTS.stream()
                .filter(request -> "tools/call".equals(request.path("method").asText()))
                .map(request -> request.at("/params/name").asText())
                .toList();
    }

    private String toolMessages(JsonNode request) {
        List<String> results = new ArrayList<>();
        request.path("messages").forEach(message -> {
            if ("tool".equals(message.path("role").asText())) {
                results.add(message.path("content").asText());
            }
        });
        return String.join("\n", results);
    }

    private static String toolCall(String name, String arguments) {
        return completion(Map.of("role", "assistant", "tool_calls", List.of(Map.of(
                "id", "call_" + name, "type", "function",
                "function", Map.of("name", name, "arguments", arguments)))), "tool_calls");
    }

    private static String answer(String content) {
        return completion(Map.of("role", "assistant", "content", content), "stop");
    }

    private static String completion(Map<String, Object> message, String finishReason) {
        try {
            return OBJECT_MAPPER.writeValueAsString(Map.of("id", "offline-completion", "object", "chat.completion",
                    "created", 1, "model", MODEL_NAME, "choices", List.of(Map.of(
                            "index", 0, "message", message, "finish_reason", finishReason))));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法序列化受控模型响应", exception);
        }
    }

    private static HttpServer modelServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/v1/chat/completions", exchange -> {
                byte[] bytes;
                int status = HttpStatus.OK.value();
                try {
                    MODEL_REQUESTS.add(OBJECT_MAPPER.readTree(exchange.getRequestBody()));
                    String reply = REPLIES.poll();
                    if (reply == null) {
                        throw new IllegalStateException("模型收到未预期的额外调用");
                    }
                    bytes = reply.getBytes(StandardCharsets.UTF_8);
                } catch (IOException | IllegalStateException exception) {
                    // 失败显式记入断言，避免替身线程异常丢失后出现假通过或请求挂起。
                    STUB_ERRORS.add(exception);
                    status = HttpStatus.INTERNAL_SERVER_ERROR.value();
                    bytes = "{}".getBytes(StandardCharsets.UTF_8);
                }
                try {
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(status, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } finally {
                    exchange.close();
                }
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    /**
     * 仅在测试启用的协议采集配置，记录真实 MCP HTTP 请求以辅助断言。
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class WireCapture {
        /**
         * 创建测试过滤器，读取下游已消费的请求缓存，不改变 MCP 处理流程。
         *
         * @return 协议请求采集过滤器
         */
        @Bean
        OncePerRequestFilter mcpWireCapture() {
            return new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                FilterChain chain) throws ServletException, IOException {
                    if (!MCP_ENDPOINT.equals(request.getRequestURI()) || !"POST".equals(request.getMethod())) {
                        chain.doFilter(request, response);
                        return;
                    }
                    ContentCachingRequestWrapper cached =
                            new ContentCachingRequestWrapper(request, REQUEST_CACHE_LIMIT);
                    try {
                        chain.doFilter(cached, response);
                    } finally {
                        byte[] body = cached.getContentAsByteArray();
                        if (body.length > 0) {
                            MCP_REQUESTS.add(OBJECT_MAPPER.readTree(body));
                        }
                    }
                }
            };
        }
    }
}
