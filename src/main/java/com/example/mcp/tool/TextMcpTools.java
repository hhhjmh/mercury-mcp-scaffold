package com.example.mcp.tool;

import java.util.Locale;

import com.example.mcp.annotation.McpServerGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

@McpServerGroup("text")
public class TextMcpTools {
    @Tool(name = "uppercase", description = "将文本中的字母转为大写")
    public String uppercase(@ToolParam(description = "要转换的文本") String text) {
        return text.toUpperCase(Locale.ROOT);
    }
}
