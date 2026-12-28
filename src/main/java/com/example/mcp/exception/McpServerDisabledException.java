package com.example.mcp.exception;

public class McpServerDisabledException extends IllegalStateException {
    public McpServerDisabledException(String message) {
        super(message);
    }
}
