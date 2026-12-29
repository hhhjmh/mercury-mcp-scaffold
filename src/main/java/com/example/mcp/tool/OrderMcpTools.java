package com.example.mcp.tool;

import java.util.Map;

import com.example.mcp.annotation.McpServerGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * 订单查询工具。示例数据保存在本地，只用于验证订单查询和跨服务的参数传递。
 */
@McpServerGroup("order")
public class OrderMcpTools {
    private static final Map<String, Order> ORDERS = Map.of(
            "ORDER-001", new Order("已发货", 199.00),
            "ORDER-002", new Order("待发货", 299.00),
            "ORDER-003", new Order("已签收", 399.00));

    /**
     * 根据订单编号查询当前状态。
     *
     * @param orderId 模拟订单编号，例如 {@code ORDER-001}
     * @return 订单当前状态
     * @throws IllegalArgumentException 订单编号为空或订单不存在
     */
    @Tool(name = "get_order_status", description = "根据订单编号查询订单当前状态（本地模拟数据）")
    public String getOrderStatus(@ToolParam(description = "订单编号") String orderId) {
        return findOrder(orderId).status();
    }

    /**
     * 查询单个订单的金额，返回数值以便后续运算工具直接使用。
     *
     * @param orderId 模拟订单编号
     * @return 以元为单位的示例金额
     * @throws IllegalArgumentException 订单编号为空或订单不存在
     */
    @Tool(name = "get_order_amount", description = "根据订单编号查询订单金额，单位为元（本地模拟数据）")
    public double getOrderAmount(@ToolParam(description = "订单编号") String orderId) {
        return findOrder(orderId).amount();
    }

    // 两个查询共用校验逻辑，由 MCP 将参数错误转换为工具错误结果。
    private Order findOrder(String orderId) {
        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException("订单编号不能为空");
        }
        Order order = ORDERS.get(orderId);
        if (order == null) {
            throw new IllegalArgumentException("订单不存在：" + orderId);
        }
        return order;
    }

    /**
     * 本地演示数据，金额字段沿用示例工具的数值类型。
     *
     * @param status 当前订单状态
     * @param amount 以元为单位的模拟金额
     */
    private record Order(String status, double amount) {
    }
}
