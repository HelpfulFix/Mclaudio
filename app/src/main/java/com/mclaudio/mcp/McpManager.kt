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
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class McpManager @Inject constructor() {

    private val gson = Gson()
    private val httpClient = OkHttpClient.Builder()
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val servers = mutableListOf<McpServerConfig>()
    private val tools = mutableListOf<McpTool>()

    // Session IDs per server (for Streamable HTTP transport)
    private val sessions = mutableMapOf<String, String>()
    private val requestId = AtomicInteger(1)

    fun addServer(config: McpServerConfig) {
        if (servers.any { it.name == config.name }) return
        servers.add(config)
        Timber.d("MCP server added: ${config.name} at ${config.url}")
    }

    fun removeServer(name: String) {
        servers.removeAll { it.name == name }
        tools.removeAll { it.serverName == name }
        sessions.remove(name)
    }

    suspend fun discoverTools(): List<McpTool> = withContext(Dispatchers.IO) {
        tools.clear()
        for (server in servers) {
            try {
                initializeSession(server)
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

    private fun initializeSession(server: McpServerConfig) {
        if (sessions.containsKey(server.name)) return

        val body = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to requestId.getAndIncrement(),
                "method" to "initialize",
                "params" to mapOf(
                    "protocolVersion" to "2025-03-26",
                    "capabilities" to emptyMap<String, Any>(),
                    "clientInfo" to mapOf(
                        "name" to "mclaudio",
                        "version" to "1.0.0"
                    )
                )
            )
        )

        val request = Request.Builder()
            .url(server.url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream")
            .build()

        val response = httpClient.newCall(request).execute()
        val sessionId = response.header("Mcp-Session-Id")
        if (sessionId != null) {
            sessions[server.name] = sessionId
            Timber.d("MCP session established: ${server.name} -> $sessionId")
        }

        // Send initialized notification
        val notifyBody = gson.toJson(
            mapOf(
                "jsonrpc" to "2.0",
                "method" to "notifications/initialized"
            )
        )

        val notifyRequest = Request.Builder()
            .url(server.url)
            .post(notifyBody.toRequestBody("application/json".toMediaType()))
            .apply { sessionId?.let { header("Mcp-Session-Id", it) } }
            .build()

        httpClient.newCall(notifyRequest).execute().close()
    }

    private fun sendRequest(server: McpServerConfig, method: String, params: Any?): JsonObject? {
        val payload = mutableMapOf<String, Any?>(
            "jsonrpc" to "2.0",
            "id" to requestId.getAndIncrement(),
            "method" to method
        )
        if (params != null) payload["params"] = params

        val requestBuilder = Request.Builder()
            .url(server.url)
            .post(gson.toJson(payload).toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream")

        sessions[server.name]?.let { requestBuilder.header("Mcp-Session-Id", it) }

        val response = httpClient.newCall(requestBuilder.build()).execute()
        val responseBody = response.body?.string() ?: return null

        // Handle SSE response (events separated by newlines)
        val jsonText = if (responseBody.startsWith("event:") || responseBody.startsWith("data:")) {
            // Extract JSON from SSE data lines
            responseBody.lines()
                .filter { it.startsWith("data:") }
                .map { it.removePrefix("data:").trim() }
                .lastOrNull { it.isNotBlank() }
        } else {
            responseBody
        }

        return try {
            jsonText?.let { JsonParser.parseString(it).asJsonObject }
        } catch (e: Exception) {
            Timber.e(e, "Failed to parse MCP response: $jsonText")
            null
        }
    }

    private fun listToolsFromServer(server: McpServerConfig): List<McpTool> {
        val json = sendRequest(server, "tools/list", null) ?: return emptyList()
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

        val json = sendRequest(
            server, "tools/call",
            mapOf("name" to toolName, "arguments" to args)
        ) ?: return McpToolResult("No response from server", isError = true)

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
