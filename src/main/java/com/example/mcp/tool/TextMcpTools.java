package com.example.mcp.tool;

import java.util.Locale;

import com.example.mcp.annotation.McpServerGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * 文本服务示例，演示模型如何使用上一轮结果生成新的文本参数。
 */
@McpServerGroup("text")
public class TextMcpTools {
    /**
     * 使用与服务器默认语言环境无关的大小写规则，保证不同部署环境下结果一致。
     *
     * @param text 要转换的文本
     * @return 转为大写的文本
     */
    @Tool(name = "uppercase", description = "将文本中的字母转为大写")
    public String uppercase(@ToolParam(description = "要转换的文本") String text) {
        return text.toUpperCase(Locale.ROOT);
    }
}
