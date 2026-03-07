package com.mclaudio.realtime

import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

// OpenAI Realtime API event types
// Reference: https://platform.openai.com/docs/api-reference/realtime

// -- Client events (sent to server) --

data class SessionUpdateEvent(
    val type: String = "session.update",
    val session: SessionConfig
)

data class SessionConfig(
    val model: String = "gpt-4o-realtime-mini",
    val modalities: List<String> = listOf("text", "audio"),
    val voice: String = "alloy",
    val instructions: String? = null,
    @SerializedName("input_audio_format")
    val inputAudioFormat: String = "pcm16",
    @SerializedName("output_audio_format")
    val outputAudioFormat: String = "pcm16",
    @SerializedName("input_audio_transcription")
    val inputAudioTranscription: InputAudioTranscription? = InputAudioTranscription(),
    @SerializedName("turn_detection")
    val turnDetection: TurnDetection? = TurnDetection(),
    val tools: List<ToolDefinition>? = null
)

data class InputAudioTranscription(
    val model: String = "whisper-1"
)

data class TurnDetection(
    val type: String = "server_vad",
    @SerializedName("threshold")
    val threshold: Double = 0.5,
    @SerializedName("prefix_padding_ms")
    val prefixPaddingMs: Int = 300,
    @SerializedName("silence_duration_ms")
    val silenceDurationMs: Int = 500
)

data class ToolDefinition(
    val type: String = "function",
    val name: String,
    val description: String,
    val parameters: JsonObject
)

data class InputAudioBufferAppendEvent(
    val type: String = "input_audio_buffer.append",
    val audio: String // base64-encoded PCM16 audio
)

data class InputAudioBufferCommitEvent(
    val type: String = "input_audio_buffer.commit"
)

data class ConversationItemCreateEvent(
    val type: String = "conversation.item.create",
    val item: ConversationItem
)

data class ConversationItem(
    val type: String = "message",
    val role: String = "user",
    val content: List<ContentPart>
)

data class ContentPart(
    val type: String, // "input_text" or "input_audio"
    val text: String? = null,
    val audio: String? = null
)

data class ResponseCreateEvent(
    val type: String = "response.create"
)

data class FunctionCallOutputEvent(
    val type: String = "conversation.item.create",
    val item: FunctionCallOutputItem
)

data class FunctionCallOutputItem(
    val type: String = "function_call_output",
    @SerializedName("call_id")
    val callId: String,
    val output: String
)

// -- Server events (received from server) --

sealed class ServerEvent {
    data class SessionCreated(val session: JsonObject) : ServerEvent()
    data class SessionUpdated(val session: JsonObject) : ServerEvent()
    data class ResponseAudioDelta(val delta: String) : ServerEvent() // base64 PCM16
    data class ResponseAudioDone(val itemId: String?) : ServerEvent()
    data class ResponseAudioTranscriptDelta(val delta: String) : ServerEvent()
    data class ResponseAudioTranscriptDone(val transcript: String) : ServerEvent()
    data class ResponseTextDelta(val delta: String) : ServerEvent()
    data class ResponseTextDone(val text: String) : ServerEvent()
    data class InputAudioBufferSpeechStarted(val audioStartMs: Int?) : ServerEvent()
    data class InputAudioBufferSpeechStopped(val audioEndMs: Int?) : ServerEvent()
    data class InputAudioTranscriptionCompleted(val transcript: String) : ServerEvent()
    data class ResponseFunctionCallArgsDone(
        val callId: String,
        val name: String,
        val arguments: String
    ) : ServerEvent()
    data class ResponseDone(val response: JsonObject?) : ServerEvent()
    data class Error(val message: String) : ServerEvent()
    data class RateLimitUpdated(val info: JsonObject?) : ServerEvent()
    data class Unknown(val type: String) : ServerEvent()
}
