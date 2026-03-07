package com.mclaudio.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mclaudio.audio.AudioManager
import com.mclaudio.data.AppPreferences
import com.mclaudio.mcp.McpManager
import com.mclaudio.realtime.RealtimeClient
import com.mclaudio.realtime.ServerEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val needsApiKey: Boolean = true
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val realtimeClient: RealtimeClient,
    private val audioManager: AudioManager,
    private val mcpManager: McpManager,
    private val prefs: AppPreferences
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState

    private var sessionJob: Job? = null
    private var audioJob: Job? = null

    init {
        viewModelScope.launch {
            val apiKey = prefs.apiKey.first()
            _uiState.update { it.copy(needsApiKey = apiKey.isBlank()) }
        }
    }

    fun saveApiKey(key: String) {
        viewModelScope.launch {
            prefs.setApiKey(key)
            _uiState.update { it.copy(needsApiKey = key.isBlank()) }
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
            val instructions = prefs.instructions.first().ifBlank { null }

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
        realtimeClient.sendTextMessage(text)
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun handleServerEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.SessionCreated -> {
                Timber.d("Session created")
                _uiState.update { it.copy(isConnected = true, isConnecting = false) }
                // Auto-start listening for hands-free mode
                startListening()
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

            is ServerEvent.ResponseFunctionCallArgsDone -> {
                handleFunctionCall(event.callId, event.name, event.arguments)
            }

            is ServerEvent.ResponseDone -> {
                _uiState.update { it.copy(isResponding = false) }
            }

            is ServerEvent.Error -> {
                Timber.e("Realtime error: ${event.message}")
                _uiState.update { it.copy(error = event.message) }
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
