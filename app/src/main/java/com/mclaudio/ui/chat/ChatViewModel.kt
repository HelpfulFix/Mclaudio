package com.mclaudio.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mclaudio.audio.AudioManager
import com.mclaudio.data.AppPreferences
import com.mclaudio.data.Project
import com.mclaudio.mcp.McpManager
import com.mclaudio.mcp.McpServerConfig
import com.mclaudio.realtime.RealtimeClient
import com.mclaudio.realtime.ServerEvent
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import javax.inject.Inject

data class ChatMessage(
    val role: String, // "user" or "assistant"
    val text: String,
    val isStreaming: Boolean = false
)

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false, // Server VAD detected user speech
    val isResponding: Boolean = false, // AI is generating/speaking
    val currentTranscript: String = "", // Live transcript of what user is saying
    val error: String? = null,
    val isLoaded: Boolean = false,
    val needsApiKey: Boolean = true,
    val savedApiKey: String = "",
    val projects: List<Project> = emptyList(),
    val selectedProject: String = "" // project name
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val realtimeClient: RealtimeClient,
    private val audioManager: AudioManager,
    private val mcpManager: McpManager,
    private val prefs: AppPreferences,
    private val okHttpClient: OkHttpClient
) : ViewModel() {

    companion object {
        private const val PROJECTS_URL = "https://spotandfix.com/apps/mclaudio-projects.json"
    }

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState

    private var sessionJob: Job? = null
    private var audioJob: Job? = null

    init {
        viewModelScope.launch {
            val apiKey = prefs.apiKey.first()
            val projects = prefs.projects.first()
            val selectedProject = prefs.selectedProjectName.first()
            _uiState.update {
                it.copy(
                    isLoaded = true,
                    needsApiKey = apiKey.isBlank(),
                    savedApiKey = apiKey,
                    projects = projects,
                    selectedProject = selectedProject
                )
            }
        }
    }

    fun saveApiKey(key: String) {
        viewModelScope.launch {
            prefs.setApiKey(key)
            _uiState.update { it.copy(needsApiKey = key.isBlank(), savedApiKey = key) }
        }
    }

    fun selectProject(name: String) {
        viewModelScope.launch {
            prefs.setSelectedProject(name)
            _uiState.update { it.copy(selectedProject = name) }
        }
    }

    fun addProject(project: Project) {
        viewModelScope.launch {
            val current = _uiState.value.projects
            if (current.any { it.name == project.name }) return@launch // no duplicates
            val updated = current + project
            prefs.setProjects(updated)
            prefs.setSelectedProject(project.name)
            _uiState.update {
                it.copy(projects = updated, selectedProject = project.name)
            }
        }
    }

    fun syncProjects() {
        viewModelScope.launch {
            try {
                val projects = withContext(Dispatchers.IO) {
                    val request = Request.Builder()
                        .url(PROJECTS_URL)
                        .build()
                    val response = okHttpClient.newCall(request).execute()
                    val body = response.body?.string() ?: return@withContext emptyList()
                    Gson().fromJson<List<Project>>(
                        body, object : TypeToken<List<Project>>() {}.type
                    )
                }
                if (projects.isNotEmpty()) {
                    prefs.setProjects(projects)
                    _uiState.update { it.copy(projects = projects) }
                    Timber.d("Synced ${projects.size} projects from server")
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to sync projects")
                _uiState.update { it.copy(error = "Failed to sync projects: ${e.message}") }
            }
        }
    }

    fun saveProjects(projects: List<Project>) {
        viewModelScope.launch {
            prefs.setProjects(projects)
            _uiState.update { it.copy(projects = projects) }
        }
    }

    fun connect() {
        viewModelScope.launch {
            val apiKey = prefs.apiKey.first()
            if (apiKey.isBlank()) {
                _uiState.update { it.copy(needsApiKey = true) }
                return@launch
            }

            val model = prefs.model.first()
            val baseInstructions = prefs.instructions.first()

            // Build instructions from selected project + base instructions
            val selectedName = _uiState.value.selectedProject
            val project = _uiState.value.projects.find { it.name == selectedName }
            val instructions = buildString {
                if (project != null) {
                    append("You are working on the project: ${project.name}")
                    if (project.description.isNotBlank()) append("\n${project.description}")
                    if (project.instructions.isNotBlank()) append("\n\n${project.instructions}")
                }
                if (baseInstructions.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append(baseInstructions)
                }
            }.ifBlank { null }

            // Configure MCP server for selected project if it has one
            if (project?.mcpServerUrl?.isNotBlank() == true) {
                mcpManager.addServer(McpServerConfig(
                    name = project.name,
                    url = project.mcpServerUrl,
                    description = project.description
                ))
                mcpManager.discoverTools()
            }

            // Get MCP tools if any servers are configured
            val tools = mcpManager.getOpenAiToolDefinitions()

            _uiState.update { it.copy(isConnecting = true, error = null) }

            sessionJob = viewModelScope.launch {
                realtimeClient.connect(
                    apiKey = apiKey,
                    model = model,
                    tools = tools,
                    instructions = instructions
                ).collect { event ->
                    handleServerEvent(event)
                }
            }
        }
    }

    fun disconnect() {
        audioJob?.cancel()
        sessionJob?.cancel()
        audioManager.stopCapture()
        audioManager.release()
        realtimeClient.disconnect()
        _uiState.update {
            it.copy(
                isConnected = false,
                isConnecting = false,
                isListening = false,
                isSpeaking = false,
                isResponding = false
            )
        }
    }

    fun startListening() {
        if (_uiState.value.isListening) return

        audioManager.initPlayback()
        _uiState.update { it.copy(isListening = true) }

        audioJob = viewModelScope.launch {
            audioManager.startCapture().collect { pcmData ->
                realtimeClient.sendAudio(pcmData)
            }
        }
    }

    fun stopListening() {
        audioJob?.cancel()
        audioManager.stopCapture()
        _uiState.update { it.copy(isListening = false, isSpeaking = false) }
    }

    fun sendText(text: String) {
        if (text.isBlank()) return

        _uiState.update { state ->
            state.copy(
                messages = state.messages + ChatMessage("user", text)
            )
        }

        // If not yet connected, wait for connection before sending
        if (!_uiState.value.isConnected) {
            viewModelScope.launch {
                // Wait up to 10 seconds for connection
                var waited = 0
                while (!_uiState.value.isConnected && waited < 100) {
                    kotlinx.coroutines.delay(100)
                    waited++
                }
                if (_uiState.value.isConnected) {
                    realtimeClient.sendTextMessage(text)
                } else {
                    _uiState.update { it.copy(error = "Failed to connect — could not send message") }
                }
            }
        } else {
            realtimeClient.sendTextMessage(text)
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun addDebugMessage(text: String) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages + ChatMessage("system", text)
            )
        }
    }

    private fun handleServerEvent(event: ServerEvent) {
        // Show all events in chat for debugging
        when (event) {
            is ServerEvent.ResponseAudioDelta -> {} // too noisy
            is ServerEvent.RateLimitUpdated -> {}
            is ServerEvent.Unknown -> addDebugMessage("[Unknown: ${event.type}]")
            else -> addDebugMessage("[${event::class.simpleName}]")
        }

        when (event) {
            is ServerEvent.SessionCreated -> {
                Timber.d("Session created")
                _uiState.update { it.copy(isConnected = true, isConnecting = false) }
            }

            is ServerEvent.SessionUpdated -> {
                Timber.d("Session updated")
            }

            is ServerEvent.InputAudioBufferSpeechStarted -> {
                Timber.d("User started speaking")
                _uiState.update { it.copy(isSpeaking = true, currentTranscript = "") }
                // Interrupt any playing response
                audioManager.interruptPlayback()
            }

            is ServerEvent.InputAudioBufferSpeechStopped -> {
                Timber.d("User stopped speaking")
                _uiState.update { it.copy(isSpeaking = false) }
            }

            is ServerEvent.InputAudioTranscriptionCompleted -> {
                val transcript = event.transcript.trim()
                if (transcript.isNotEmpty()) {
                    Timber.d("User said: $transcript")
                    _uiState.update { state ->
                        state.copy(
                            messages = state.messages + ChatMessage("user", transcript),
                            currentTranscript = ""
                        )
                    }
                }
            }

            is ServerEvent.ResponseAudioDelta -> {
                _uiState.update { it.copy(isResponding = true) }
                audioManager.playAudioChunk(event.delta)
            }

            is ServerEvent.ResponseAudioDone -> {
                // Audio for this item is done
            }

            is ServerEvent.ResponseAudioTranscriptDelta -> {
                // Update streaming assistant message
                _uiState.update { state ->
                    val messages = state.messages.toMutableList()
                    val lastMsg = messages.lastOrNull()
                    if (lastMsg != null && lastMsg.role == "assistant" && lastMsg.isStreaming) {
                        messages[messages.lastIndex] = lastMsg.copy(
                            text = lastMsg.text + event.delta
                        )
                    } else {
                        messages.add(ChatMessage("assistant", event.delta, isStreaming = true))
                    }
                    state.copy(messages = messages)
                }
            }

            is ServerEvent.ResponseAudioTranscriptDone -> {
                // Finalize the assistant message
                _uiState.update { state ->
                    val messages = state.messages.toMutableList()
                    val lastMsg = messages.lastOrNull()
                    if (lastMsg != null && lastMsg.role == "assistant" && lastMsg.isStreaming) {
                        messages[messages.lastIndex] = lastMsg.copy(isStreaming = false)
                    }
                    state.copy(messages = messages)
                }
            }

            is ServerEvent.ResponseTextDelta -> {
                _uiState.update { state ->
                    val messages = state.messages.toMutableList()
                    val lastMsg = messages.lastOrNull()
                    if (lastMsg != null && lastMsg.role == "assistant" && lastMsg.isStreaming) {
                        messages[messages.lastIndex] = lastMsg.copy(
                            text = lastMsg.text + event.delta
                        )
                    } else {
                        messages.add(ChatMessage("assistant", event.delta, isStreaming = true))
                    }
                    state.copy(messages = messages)
                }
            }

            is ServerEvent.ResponseTextDone -> {
                _uiState.update { state ->
                    val messages = state.messages.toMutableList()
                    val lastMsg = messages.lastOrNull()
                    if (lastMsg != null && lastMsg.role == "assistant" && lastMsg.isStreaming) {
                        messages[messages.lastIndex] = lastMsg.copy(isStreaming = false)
                    }
                    state.copy(messages = messages)
                }
            }

            is ServerEvent.ConversationItemDone -> {
                // GA format: extract text from completed conversation item
                val item = event.item
                val role = item.get("role")?.asString
                val itemType = item.get("type")?.asString
                if (role == "assistant" && itemType == "message") {
                    val content = item.getAsJsonArray("content")
                    if (content != null) {
                        val textParts = mutableListOf<String>()
                        for (i in 0 until content.size()) {
                            val part = content[i].asJsonObject
                            val text = part.get("text")?.asString
                                ?: part.get("transcript")?.asString
                            if (text != null) textParts.add(text)
                        }
                        val fullText = textParts.joinToString("\n").trim()
                        if (fullText.isNotEmpty()) {
                            _uiState.update { state ->
                                val messages = state.messages.toMutableList()
                                val lastMsg = messages.lastOrNull()
                                // Skip if streaming deltas already captured this message
                                if (lastMsg != null && lastMsg.role == "assistant" &&
                                    (lastMsg.isStreaming || lastMsg.text == fullText)) {
                                    if (lastMsg.isStreaming) {
                                        messages[messages.lastIndex] = ChatMessage("assistant", fullText)
                                    }
                                } else {
                                    messages.add(ChatMessage("assistant", fullText))
                                }
                                state.copy(messages = messages)
                            }
                        }
                    }
                }
            }

            is ServerEvent.ResponseFunctionCallArgsDone -> {
                handleFunctionCall(event.callId, event.name, event.arguments)
            }

            is ServerEvent.ResponseDone -> {
                val resp = event.response
                val status = resp?.get("status")?.asString
                if (status == "failed") {
                    val error = resp?.getAsJsonObject("status_details")
                        ?.getAsJsonObject("error")
                    val errorMsg = error?.get("message")?.asString ?: "Unknown error"
                    val errorCode = error?.get("code")?.asString ?: ""
                    Timber.e("Response failed: $errorCode - $errorMsg")
                    _uiState.update { it.copy(error = "$errorCode: $errorMsg") }
                }
                _uiState.update { it.copy(isResponding = false) }
            }

            is ServerEvent.Error -> {
                Timber.e("Realtime error: ${event.message}")
                addDebugMessage("[ERROR] ${event.message}")
                _uiState.update {
                    it.copy(
                        error = event.message,
                        isConnecting = false,
                        isConnected = false
                    )
                }
            }

            is ServerEvent.RateLimitUpdated -> { /* ignore */ }
            is ServerEvent.Unknown -> { /* ignore */ }
        }
    }

    private fun handleFunctionCall(callId: String, name: String, arguments: String) {
        viewModelScope.launch {
            Timber.d("Function call: $name($arguments)")
            val result = mcpManager.executeTool(name, arguments)
            realtimeClient.sendFunctionCallOutput(callId, result.content)
        }
    }

    override fun onCleared() {
        super.onCleared()
        disconnect()
    }
}
