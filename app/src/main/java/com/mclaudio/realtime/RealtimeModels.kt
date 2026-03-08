package com.mclaudio.realtime

import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

// OpenAI Realtime API event types (GA format)

// -- Client events --

data class SessionUpdateEvent(
    val type: String = "session.update",
    val session: SessionConfig
)

data class SessionConfig(
    val type: String = "realtime",
    val instructions: String? = null,
    @SerializedName("output_modalities")
    val outputModalities: List<String>? = listOf("text"),
    val audio: AudioConfig? = AudioConfig(),
    val tools: List<ToolDefinition>? = null
)

data class AudioConfig(
    val input: AudioInputConfig? = AudioInputConfig(),
    val output: AudioOutputConfig? = AudioOutputConfig()
)

data class AudioInputConfig(
    val format: AudioFormat = AudioFormat(),
    @SerializedName("turn_detection")
    val turnDetection: TurnDetection? = TurnDetection(),
    val transcription: InputAudioTranscription? = InputAudioTranscription()
)

data class TurnDetection(
    val type: String = "semantic_vad",
    val eagerness: String = "auto",
    @SerializedName("create_response")
    val createResponse: Boolean = true,
    @SerializedName("interrupt_response")
    val interruptResponse: Boolean = true
)

data class AudioOutputConfig(
    val format: AudioFormat = AudioFormat(),
    val voice: String = "ash"
)

data class AudioFormat(
    val type: String = "audio/pcm",
    val rate: Int = 24000
)

data class InputAudioTranscription(
    val model: String = "whisper-1"
)

data class ToolDefinition(
    val type: String = "function",
    val name: String,
    val description: String,
    val parameters: JsonObject
)

data class InputAudioBufferAppendEvent(
    val type: String = "input_audio_buffer.append",
    val audio: String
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
    val type: String,
    val text: String? = null,
    val audio: String? = null
)

data class ResponseCreateEvent(
    val type: String = "response.create",
    val response: ResponseCreateConfig? = null
)

data class ResponseCreateConfig(
    @SerializedName("output_modalities")
    val outputModalities: List<String>? = null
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

// -- Server events --

sealed class ServerEvent {
    data class SessionCreated(val session: JsonObject) : ServerEvent()
    data class SessionUpdated(val session: JsonObject) : ServerEvent()
    data class ResponseAudioDelta(val delta: String) : ServerEvent()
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
    data class ConversationItemDone(val item: JsonObject) : ServerEvent()
    data class ResponseDone(val response: JsonObject?) : ServerEvent()
    data class Error(val message: String) : ServerEvent()
    data class RateLimitUpdated(val info: JsonObject?) : ServerEvent()
    data class Unknown(val type: String) : ServerEvent()
}
