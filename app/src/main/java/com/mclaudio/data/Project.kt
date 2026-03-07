package com.mclaudio.data

data class Project(
    val name: String,
    val description: String = "",
    val instructions: String = "", // System prompt context for this project
    val mcpServerUrl: String = "" // Optional MCP server URL for this project
)
