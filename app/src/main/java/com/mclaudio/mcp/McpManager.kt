package com.mclaudio.mcp

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mclaudio.realtime.ToolDefinition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * MCP Client that connects to MCP servers via SSE/HTTP transport.
 * Discovers tools from each server and bridges them to OpenAI function calling.
 */
@Singleton
class McpManager @Inject constructor() {

    private val gson = Gson()
    private val httpClient = OkHttpClient.Builder()
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val servers = mutableListOf<McpServerConfig>()
    private val tools = mutableListOf<McpTool>()

    fun addServer(config: McpServerConfig) {
        servers.add(config)
        Timber.d("MCP server added: ${config.name} at ${config.url}")
    }

    fun removeServer(name: String) {
        servers.removeAll { it.name == name }
        tools.removeAll { it.serverName == name }
    }

    suspend fun discoverTools(): List<McpTool> = withContext(Dispatchers.IO) {
        tools.clear()
        for (server in servers) {
            try {
                val discovered = listToolsFromServer(server)
                tools.addAll(discovered)
                Timber.d("Discovered ${discovered.size} tools from ${server.name}")
            } catch (e: Exception) {
                Timber.e(e, "Failed to discover tools from ${server.name}")
            }
        }
        tools.toList()
    }

    fun getOpenAiToolDefinitions(): List<ToolDefinition> {
        return tools.map { tool ->
            ToolDefinition(
                name = "${tool.serverName}__${tool.name}",
                description = tool.description,
                parameters = tool.inputSchema
            )
        }
    }

    suspend fun executeTool(name: String, arguments: String): McpToolResult =
        withContext(Dispatchers.IO) {
            // Tool names are prefixed: "serverName__toolName"
            val parts = name.split("__", limit = 2)
            if (parts.size != 2) {
                return@withContext McpToolResult("Invalid tool name: $name", isError = true)
            }
            val serverName = parts[0]
            val toolName = parts[1]

            val server = servers.find { it.name == serverName }
                ?: return@withContext McpToolResult("Server not found: $serverName", isError = true)

            try {
                callToolOnServer(server, toolName, arguments)
            } catch (e: Exception) {
                Timber.e(e, "Failed to execute tool $name")
                McpToolResult("Error: ${e.message}", isError = true)
            }
        }

    private fun listToolsFromServer(server: McpServerConfig): List<McpTool> {
        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to 1,
                "method" to "tools/list"
            )
        )

        val request = Request.Builder()
            .url(server.url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        val response = httpClient.newCall(request).execute()
        val responseBody = response.body?.string() ?: return emptyList()
        val json = JsonParser.parseString(responseBody).asJsonObject
        val result = json.getAsJsonObject("result") ?: return emptyList()
        val toolsArray = result.getAsJsonArray("tools") ?: return emptyList()

        return toolsArray.map { element ->
            val obj = element.asJsonObject
            McpTool(
                serverName = server.name,
                name = obj.get("name").asString,
                description = obj.get("description")?.asString ?: "",
                inputSchema = obj.getAsJsonObject("inputSchema") ?: JsonObject()
            )
        }
    }

    private fun callToolOnServer(
        server: McpServerConfig,
        toolName: String,
        arguments: String
    ): McpToolResult {
        val args = try {
            JsonParser.parseString(arguments).asJsonObject
        } catch (e: Exception) {
            JsonObject()
        }

        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to 1,
                "method" to "tools/call",
                "params" to mapOf(
                    "name" to toolName,
                    "arguments" to args
                )
            )
        )

        val request = Request.Builder()
            .url(server.url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        val response = httpClient.newCall(request).execute()
        val responseBody = response.body?.string()
            ?: return McpToolResult("Empty response", isError = true)

        val json = JsonParser.parseString(responseBody).asJsonObject

        // Check for JSON-RPC error
        val error = json.getAsJsonObject("error")
        if (error != null) {
            return McpToolResult(error.get("message")?.asString ?: "Unknown error", isError = true)
        }

        val result = json.getAsJsonObject("result")
        val content = result?.getAsJsonArray("content")
        if (content != null && content.size() > 0) {
            val firstContent = content[0].asJsonObject
            val text = firstContent.get("text")?.asString ?: firstContent.toString()
            val isError = result.get("isError")?.asBoolean ?: false
            return McpToolResult(text, isError)
        }

        return McpToolResult(result?.toString() ?: "No result")
    }
}
