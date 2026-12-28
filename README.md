# Mercury MCP Scaffold

## 1. 项目简介

基于 Java 17、Spring Boot 3.5.8 和 Spring AI 1.1.2 的 Maven 单模块 Demo。
一个应用可以启动多个独立的 MCP Server，自动注册工具，支持大模型按需选择工具并跨服务连续调用。

| 服务 ID | Streamable HTTP 端点 | 工具 |
| --- | --- | --- |
| math | `/mcp` | add、subtract、multiply、divide |
| text | `/mcp/text` | uppercase |
| order | `/mcp/order` | get_order_status、get_order_amount |

订单服务使用本地模拟数据。ORDER-001、ORDER-002、ORDER-003 的金额分别为 199、299、399 元。

## 2. 项目架构

```mermaid
flowchart LR
    U[用户] --> A[POST /api/chat]
    A --> C[ChatService]
    C <-->|工具选择与结果| L[大模型]
    C --> M[MCP Client]
    M -->|Streamable HTTP| S[多个 MCP Server]
    S --> T["@Tool 业务方法"]
```

Spring Boot 启动时按配置创建 Server。首次聊天时，Client 分别连接已启用的 Server 并发现工具。
大模型决定调用哪个工具，也可以用上一步的返回值构造下一次调用的参数。

```text
├── postman/                         # 工具直调和 AI 聊天集合
└── src/
    ├── main/java/com/example/mcp/
    │   ├── McpDemoApplication.java  # 启动类
    │   ├── annotation/              # @McpServerGroup
    │   ├── config/                  # Server 和 Client 装配
    │   ├── registry/                # 工具分组和服务注册
    │   ├── tool/                    # 业务工具
    │   └── service/                 # 模型调用
    ├── main/resources/application.yml
    └── test/                        # 自动化测试及独立配置
```

## 3. 环境配置与启动

准备 JDK 17、Maven 和支持 Tool Calling 的 OpenAI 兼容模型 API Key。
[application.yml](src/main/resources/application.yml) 已包含三个示例服务，默认端口为 8080。

在 PowerShell 中设置当前终端的环境变量，然后从项目根目录启动。

```powershell
$env:SPRING_AI_OPENAI_API_KEY = '替换为自己的 API Key'
mvn spring-boot:run
```

使用 IDEA 时，在运行配置中设置同名环境变量，工作目录选择项目根目录，运行 `McpDemoApplication`。
也可以在根目录的 `config/mercury-local.yml` 中按公共配置的 `spring.ai.openai` 层级填写个人配置。
该文件自动加载，已被 Git 忽略，不放入发布 JAR。已有本地配置时无需重复设置密钥或启用 Profile。

更换模型时可设置 `SPRING_AI_OPENAI_BASE_URL`、`OPENAI_CHAT_PATH` 和 `SPRING_AI_OPENAI_CHAT_OPTIONS_MODEL`。
根地址与接口路径应能拼成模型服务的完整请求地址。执行 `mvn test` 可运行本地模拟模型测试。

## 4. 如何新增 MCP Tool

在已有的 `@McpServerGroup` 工具类中增加一个带 `@Tool` 的 public 实例方法。
例如，在 `TextMcpTools` 中添加以下方法，重启后即可通过 `/mcp/text` 调用。

```java
@Tool(name = "trim_text", description = "移除文本首尾空白字符")
public String trimText(@ToolParam(description = "原始文本") String text) {
    return text.strip();
}
```

所有已启用服务的工具名应保持唯一。工具描述和参数说明会提供给大模型。

## 5. 如何新增 MCP Server

**第一步，增加单位换算服务配置。** 在 `src/main/resources/application.yml` 的 `mercury.mcp.servers` 下追加以下内容，与 `math` 同级。

```yaml
      unit:
        enabled: true
        name: unit-mcp-server
        version: 1.0.0
        endpoint: /mcp/unit
```

**第二步，新增业务工具类。** 创建 `src/main/java/com/example/mcp/tool/UnitMcpTools.java`。

```java
package com.example.mcp.tool;

import com.example.mcp.annotation.McpServerGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

@McpServerGroup("unit")
public class UnitMcpTools {
    @Tool(name = "centimeters_to_meters", description = "将厘米转换为米")
    public double toMeters(@ToolParam(description = "长度，单位为厘米") double centimeters) {
        return centimeters / 100.0;
    }
}
```

`@McpServerGroup("unit")` 中的 ID 必须与 YAML 中的 `unit` 一致。同一服务可以有多个工具类。
重启后，Spring 自动发现工具类、按 ID 分组并注册服务和端点。聊天客户端会自动发现新工具，无需修改公共框架代码。

**关闭或替换示例服务**

- 临时关闭某个服务时，将对应的 `enabled` 设为 `false` 并重启。保留工具类时也要保留分组配置。
- 完全替换示例时，删除 `MathMcpTools`、`TextMcpTools`、`OrderMcpTools` 和对应的 `math`、`text`、`order` 配置。
- 按以上两步添加自己的服务和工具类，同步调整 `src/test/resources/application.yml` 及依赖示例的测试用例。
- 按需修改 Postman 的端点、参数和断言。原有 `GET /api/mcp/tools` 仅查询数学服务，移除该服务后会返回 503。

## 6. 接口测试

启动应用后，将以下集合导入 Postman，任选请求点击 **Send**。

- [MCP 工具直调](postman/Mercury-MCP.postman_collection.json) 可查询工具列表或直接调用工具。脚本自动管理会话，不调用模型。
- [AI 聊天](postman/Mercury-AI-Chat.postman_collection.json) 由模型自主选择工具，使用服务端配置的 API Key，可能产生费用。

向 `POST http://localhost:8080/api/chat` 发送 JSON 消息，示例会依次使用订单、数学和文本服务。

```json
{
  "message": "请查询订单ORDER-002的金额，计算购买4份的总金额，将总金额取整数形式拼接到小写前缀total-后面，再把完整字符串转换为大写。只返回最终字符串。"
}
```

返回示例中，`toolCalls` 记录实际调用的服务及工具。

```json
{
  "answer": "TOTAL-1196",
  "toolCalls": [
    {"server": "order-mcp-server", "tool": "get_order_amount"},
    {"server": "math-mcp-server", "tool": "multiply"},
    {"server": "text-mcp-server", "tool": "uppercase"}
  ]
}
```
