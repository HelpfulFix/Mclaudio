package com.mclaudio.mcp

import com.google.gson.JsonObject

data class McpServerConfig(
    val name: String,
    val url: String, // SSE endpoint URL for the MCP server
    val description: String = ""
)

data class McpTool(
    val serverName: String,
    val name: String,
    val description: String,
    val inputSchema: JsonObject
)

data class McpToolCall(
    val serverName: String,
    val toolName: String,
    val arguments: JsonObject
)

data class McpToolResult(
    val content: String,
    val isError: Boolean = false
)
