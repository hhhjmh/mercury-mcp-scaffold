package com.example.mcp.tool;

import java.util.Map;

import com.example.mcp.annotation.McpServerGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/** 脚手架的本地模拟订单，不连接真实订单系统。 */
@McpServerGroup("order")
public class OrderMcpTools {
    private record Order(String status, double amount) {
    }

    private static final Map<String, Order> ORDERS = Map.of(
            "ORDER-001", new Order("已发货", 199.00),
            "ORDER-002", new Order("待发货", 299.00),
            "ORDER-003", new Order("已签收", 399.00));

    @Tool(name = "get_order_status", description = "根据订单编号查询订单当前状态（本地模拟数据）")
    public String getOrderStatus(@ToolParam(description = "订单编号") String orderId) {
        return findOrder(orderId).status();
    }

    @Tool(name = "get_order_amount", description = "根据订单编号查询订单金额，单位为元（本地模拟数据）")
    public double getOrderAmount(@ToolParam(description = "订单编号") String orderId) {
        return findOrder(orderId).amount();
    }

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
}
