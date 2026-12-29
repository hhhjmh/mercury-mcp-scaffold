package com.example.mcp.tool;

import com.example.mcp.annotation.McpServerGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * MCP 服务端的四则运算工具，仅通过服务端配置导出，不直接注册到 ChatClient。
 */
@McpServerGroup("math")
public class MathMcpTools {
    /**
     * 计算两个数字的和。
     *
     * @param a 第一个数字，参数名同时用于 MCP 工具 Schema
     * @param b 第二个数字，参数名同时用于 MCP 工具 Schema
     * @return 有限的加法结果
     * @throws IllegalArgumentException 计算结果不是有限数字时抛出
     */
    @Tool(name = "add", description = "计算两个数字的和")
    public double add(@ToolParam(description = "第一个数字") double a,
                      @ToolParam(description = "第二个数字") double b) {
        return finite(a + b);
    }

    /**
     * 从被减数中减去减数。
     *
     * @param a 被减数
     * @param b 减数
     * @return 有限的减法结果
     * @throws IllegalArgumentException 计算结果不是有限数字时抛出
     */
    @Tool(name = "subtract", description = "计算两个数字的差，a减去b")
    public double subtract(@ToolParam(description = "被减数") double a,
                           @ToolParam(description = "减数") double b) {
        return finite(a - b);
    }

    /**
     * 计算两个数字的乘积。
     *
     * @param a 第一个因数
     * @param b 第二个因数
     * @return 有限的乘法结果
     * @throws IllegalArgumentException 计算结果不是有限数字时抛出
     */
    @Tool(name = "multiply", description = "计算两个数字的乘积")
    public double multiply(@ToolParam(description = "第一个因数") double a,
                           @ToolParam(description = "第二个因数") double b) {
        return finite(a * b);
    }

    /**
     * 用被除数除以非零除数，错误由 MCP 服务端转换为工具错误结果。
     *
     * @param a 被除数
     * @param b 除数，不能为正零或负零
     * @return 有限的除法结果
     * @throws IllegalArgumentException 除数为零或计算结果不是有限数字时抛出
     */
    @Tool(name = "divide", description = "计算两个数字的商，a除以b；除数不能为零")
    public double divide(@ToolParam(description = "被除数") double a,
                         @ToolParam(description = "除数，不能为零") double b) {
        if (b == 0) {
            throw new IllegalArgumentException("除数不能为零");
        }
        return finite(a / b);
    }

    // 浮点运算可能产生无穷大或 NaN，返回前统一检查，避免将无效值传入下一步工具。
    private static double finite(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("输入或计算结果超出有限数字范围");
        }
        return value;
    }
}
