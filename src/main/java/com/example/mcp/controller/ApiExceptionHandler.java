package com.example.mcp.controller;

import java.util.Map;

import com.example.mcp.exception.McpServerDisabledException;
import com.example.mcp.exception.UpstreamCallException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 统一保持 error 字段和原有 HTTP 错误状态，避免将第三方异常原文暴露给调用方。
 */
@RestControllerAdvice(assignableTypes = {ChatController.class, McpToolController.class})
public class ApiExceptionHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final String ERROR_FIELD = "error";
    private static final String UPSTREAM_ERROR_PREFIX =
            "LLM或MCP调用失败，请检查连接、API Key和模型Tool Calling能力：";

    /**
     * 将服务未启用的情况与上游连接失败区分开，返回 HTTP 503。
     *
     * @param exception 包含可公开的服务状态说明
     * @return 供调用方判断服务可用性的错误信息
     */
    @ExceptionHandler(McpServerDisabledException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Map<String, String> disabled(McpServerDisabledException exception) {
        return Map.of(ERROR_FIELD, exception.getMessage());
    }

    /**
     * 处理输入参数错误。
     *
     * @param exception 参数校验异常
     * @return 原有 error 错误契约
     */
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> invalid(IllegalArgumentException exception) {
        // 使用固定提示，避免将框架异常中携带的请求内容返回给调用方。
        return Map.of(ERROR_FIELD, "message不能为空");
    }

    /**
     * 返回已经过安全封装的 MCP 或模型调用错误。
     *
     * @param exception 包含安全说明且保留底层原因的调用异常
     * @return 原有 error 错误契约
     */
    @ExceptionHandler(UpstreamCallException.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    public Map<String, String> upstream(UpstreamCallException exception) {
        return Map.of(ERROR_FIELD, UPSTREAM_ERROR_PREFIX + exception.getMessage());
    }

    /**
     * 在 HTTP 边界兜底处理未预期异常，记录异常类型而不记录敏感请求或响应。
     *
     * @param exception 未预期异常
     * @return 保持 HTTP 502 和 error 字段的安全说明
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    public Map<String, String> unexpected(Exception exception) {
        LOGGER.error("请求处理失败，异常类型：{}", exception.getClass().getName());
        return Map.of(ERROR_FIELD, UPSTREAM_ERROR_PREFIX + "请求处理失败");
    }
}
