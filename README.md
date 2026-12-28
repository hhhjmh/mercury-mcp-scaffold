# Spring AI Alibaba MCP 最小 Demo

## 1. 项目简介

基于 Spring Boot 3.5.8、Spring AI 1.1.2 和 Java 17 的 Maven 单模块 MCP 演示项目。
版本基线兼容 Spring AI Alibaba 1.1.2.2，当前使用 Spring AI 官方组件实现核心功能：

- MCP Server 注册加、减、乘、除四个工具。
- MCP Client 通过真实 Streamable HTTP 发现和调用工具。
- LLM 通过 Tool Calling 自动选择 MCP 工具，基于执行结果生成回答。

所有组件运行在同一个 Spring Boot 进程中，无需单独启动 MCP 服务。

## 2. 项目架构

```mermaid
flowchart LR
    U[用户] --> C[ChatController] --> S[ChatService] --> CC[ChatClient]
    CC --> L[LLM] --> MC[MCP Client] --> MS[MCP Server] --> T[MathMcpTools]
    T -.工具结果.-> MS -.-> MC -.-> L
    L -.最终回答，经 ChatClient 和接口返回.-> U
```

图中的模型工具选择由 Spring AI 接收并转交 MCP Client 执行，工具结果返回 LLM 后生成最终回答。

```text
├── pom.xml
└── src/
    ├── main/java/com/example/mcp/
    │   ├── McpDemoApplication.java
    │   ├── config/        # McpServerConfig、McpClientConfig：装配与连接配置
    │   ├── controller/    # 两个 REST Controller 与统一异常处理
    │   ├── service/       # ChatService：调用 ChatClient
    │   ├── tool/          # MathMcpTools：四则运算实现
    │   ├── dto/           # ChatRequest、ChatResponse：接口数据
    │   └── exception/     # UpstreamCallException：安全封装上游异常
    ├── main/resources/application.yml
    └── test/java/com/example/mcp/
        ├── tool/MathMcpToolsTest.java
        └── integration/McpIntegrationTest.java
```

## 3. 环境配置与启动

准备 Java 17、Maven，以及支持 OpenAI 兼容协议和 Tool Calling 的大模型 API。
以下是 `application.yml` 模型配置的环境变量写法示例；标准环境变量也可直接覆盖当前配置：

```yaml
spring:
  ai:
    openai:
      api-key: ${SPRING_AI_OPENAI_API_KEY}
      base-url: ${SPRING_AI_OPENAI_BASE_URL:https://api.deepseek.com}
      chat:
        completions-path: /chat/completions
        options:
          model: ${SPRING_AI_OPENAI_CHAT_OPTIONS_MODEL:deepseek-flash}
```

模型名称可按提供商修改，`base-url` 与 `completions-path` 应配套设置，不重复填写完整请求地址。
在 PowerShell 中设置自己的 API Key，再于项目根目录启动：

```powershell
$env:SPRING_AI_OPENAI_API_KEY = '替换为自己的 API Key'
mvn spring-boot:run
```

默认 REST 地址为 `http://localhost:8080`，MCP 端点为 `http://localhost:8080/mcp`。

## 4. MCP 接口测试

启动应用后，在 Postman 中测试以下两个接口。

**GET /api/mcp/tools**

请求 `http://localhost:8080/api/mcp/tools`，查看 MCP Client 实际发现的工具列表。
返回数组包含 `add`、`subtract`、`multiply`、`divide`，每项提供名称、描述及 `inputSchema`。
此接口通过真实 MCP 工具发现获取数据，无需调用外部模型。

**POST /api/chat**

请求 `http://localhost:8080/api/chat`，设置 `Content-Type: application/json`。
在 Postman 的 Body 中选择 **raw → JSON**，填写：

```json
{
  "message": "请先计算12加8，再将结果乘以3"
}
```

预期回答包含 `60`，响应示例为 `{"answer":"计算结果为60"}`，具体措辞由模型生成。
其他加减乘除操作可修改 `message` 测试；除数为零时，工具返回明确错误供模型解释。

**最终答案正确不等于 MCP 一定被调用。** 可通过服务端工具调用记录或 MCP 协议日志确认实际 Tool Calling；
现有集成测试也检查真实 `tools/call` 请求和服务端执行记录，不仅检查回答数字。

## 5. 核心实现说明

- `MathMcpTools`：使用 `@Tool`、`@ToolParam` 定义四则运算工具及参数。
- `McpServerConfig`：将工具注册到官方 MCP Server，使用 SYNC 模式和 Streamable HTTP。
- `McpClientConfig`：首次 API 请求时连接本机服务，完成握手、工具发现并适配为远程工具回调。
- `ChatService`：通过 ChatClient 让 LLM 选择并调用 MCP 工具，再获取最终回答。

工具列表接口与问答服务复用同一发现来源，不将本地计算方法直接注册到 ChatClient。

MCP Server 注册工具 → MCP Client 发现工具 → LLM 选择工具 → MCP 执行 → LLM 返回答案。
