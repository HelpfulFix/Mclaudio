package com.mclaudio.realtime

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RealtimeClient @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    companion object {
        private const val REALTIME_URL = "wss://api.openai.com/v1/realtime"
        private const val DEFAULT_MODEL = "gpt-4o-mini-realtime-preview"
    }

    private val gson = Gson()
    private var webSocket: WebSocket? = null

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

    fun connect(
        apiKey: String,
        model: String = DEFAULT_MODEL,
        tools: List<ToolDefinition> = emptyList(),
        instructions: String? = null
    ): Flow<ServerEvent> = callbackFlow {
        _connectionState.value = ConnectionState.CONNECTING

        val url = "$REALTIME_URL?model=$model"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .build()

        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                Timber.d("Realtime WebSocket connected, response: ${response.code}")
                _connectionState.value = ConnectionState.CONNECTED

                // Configure session for text-only mode (no audio config needed)
                val sessionConfig = SessionConfig(
                    instructions = instructions,
                    audio = null,
                    tools = tools.ifEmpty { null }
                )
                val updateEvent = SessionUpdateEvent(session = sessionConfig)
                val json = gson.toJson(updateEvent)
                Timber.d("Sending session.update: $json")
                ws.send(json)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                // Log non-audio events (audio deltas are too noisy)
                if (!text.contains("audio") || text.length < 500) {
                    Timber.d("RAW EVENT: ${text.take(300)}")
                }
                val event = parseServerEvent(text)
                // Attach raw preview for Unknown events
                if (event is ServerEvent.Unknown) {
                    trySend(ServerEvent.Unknown(text.take(200)))
                } else {
                    trySend(event)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                Timber.e(t, "Realtime WebSocket error")
                _connectionState.value = ConnectionState.ERROR
                trySend(ServerEvent.Error(t.message ?: "WebSocket connection failed"))
                close()
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                Timber.d("Realtime WebSocket closed: $code $reason")
                _connectionState.value = ConnectionState.DISCONNECTED
                close()
            }
        }

        webSocket = okHttpClient.newWebSocket(request, listener)

        awaitClose {
            disconnect()
        }
    }

    fun sendAudio(pcm16Data: ByteArray) {
        val base64Audio = Base64.encodeToString(pcm16Data, Base64.NO_WRAP)
        val event = InputAudioBufferAppendEvent(audio = base64Audio)
        webSocket?.send(gson.toJson(event))
    }

    fun sendTextMessage(text: String) {
        if (webSocket == null) {
            Timber.e("sendTextMessage called but webSocket is null!")
            return
        }

        // Clear audio buffer to prevent VAD interference
        val clearEvent = JsonObject().apply { addProperty("type", "input_audio_buffer.clear") }
        webSocket?.send(gson.toJson(clearEvent))

        // Add text message to conversation
        val item = ConversationItem(
            type = "message",
            role = "user",
            content = listOf(ContentPart(type = "input_text", text = text))
        )
        val createEvent = ConversationItemCreateEvent(item = item)
        val createJson = gson.toJson(createEvent)
        Timber.d("Sending conversation.item.create: $createJson")
        webSocket?.send(createJson)

        // Request text response explicitly
        val responseJson = gson.toJson(ResponseCreateEvent(
            response = ResponseCreateConfig(outputModalities = listOf("text"))
        ))
        Timber.d("Sending response.create: $responseJson")
        webSocket?.send(responseJson)
    }

    fun sendFunctionCallOutput(callId: String, output: String) {
        val item = FunctionCallOutputItem(callId = callId, output = output)
        val event = FunctionCallOutputEvent(item = item)
        webSocket?.send(gson.toJson(event))

        // Trigger a new response after providing function output
        webSocket?.send(gson.toJson(ResponseCreateEvent()))
    }

    fun disconnect() {
        webSocket?.close(1000, "User disconnected")
        webSocket = null
        _connectionState.value = ConnectionState.DISCONNECTED
    }

    private fun parseServerEvent(json: String): ServerEvent {
        return try {
            val obj = JsonParser.parseString(json).asJsonObject
            val type = obj.get("type")?.asString ?: return ServerEvent.Unknown("no-type")

            when (type) {
                "session.created" -> ServerEvent.SessionCreated(
                    obj.getAsJsonObject("session") ?: JsonObject()
                )
                "session.updated" -> ServerEvent.SessionUpdated(
                    obj.getAsJsonObject("session") ?: JsonObject()
                )

                // Audio streaming events
                "response.audio.delta" -> ServerEvent.ResponseAudioDelta(
                    obj.get("delta")?.asString ?: ""
                )
                "response.audio.done" -> ServerEvent.ResponseAudioDone(
                    obj.get("item_id")?.asString
                )
                "response.audio_transcript.delta" -> ServerEvent.ResponseAudioTranscriptDelta(
                    obj.get("delta")?.asString ?: ""
                )
                "response.audio_transcript.done" -> ServerEvent.ResponseAudioTranscriptDone(
                    obj.get("transcript")?.asString ?: ""
                )

                // Text streaming events
                "response.text.delta" -> ServerEvent.ResponseTextDelta(
                    obj.get("delta")?.asString ?: ""
                )
                "response.text.done" -> ServerEvent.ResponseTextDone(
                    obj.get("text")?.asString ?: ""
                )

                // GA: output_text content part events
                "response.content_part.delta",
                "response.output_text.delta" -> {
                    val delta = obj.get("delta")?.asString ?: ""
                    ServerEvent.ResponseTextDelta(delta)
                }
                "response.content_part.done",
                "response.output_text.done" -> {
                    val text = obj.get("text")?.asString
                        ?: obj.get("delta")?.asString ?: ""
                    ServerEvent.ResponseTextDone(text)
                }

                // GA: audio content part events
                "response.audio_part.delta",
                "response.output_audio.delta" -> ServerEvent.ResponseAudioDelta(
                    obj.get("delta")?.asString ?: ""
                )
                "response.audio_part.done",
                "response.output_audio.done" -> ServerEvent.ResponseAudioDone(
                    obj.get("item_id")?.asString
                )
                "response.output_audio_transcript.delta" -> ServerEvent.ResponseAudioTranscriptDelta(
                    obj.get("delta")?.asString ?: ""
                )
                "response.output_audio_transcript.done" -> ServerEvent.ResponseAudioTranscriptDone(
                    obj.get("transcript")?.asString ?: ""
                )

                // VAD events
                "input_audio_buffer.speech_started" -> ServerEvent.InputAudioBufferSpeechStarted(
                    obj.get("audio_start_ms")?.asInt
                )
                "input_audio_buffer.speech_stopped" -> ServerEvent.InputAudioBufferSpeechStopped(
                    obj.get("audio_end_ms")?.asInt
                )

                // Transcription
                "conversation.item.input_audio_transcription.completed" ->
                    ServerEvent.InputAudioTranscriptionCompleted(
                        obj.get("transcript")?.asString ?: ""
                    )

                // GA: conversation.item.done - extract text/audio from completed item
                "conversation.item.done" -> {
                    val item = obj.getAsJsonObject("item") ?: JsonObject()
                    ServerEvent.ConversationItemDone(item)
                }

                // Function calls
                "response.function_call_arguments.done" -> ServerEvent.ResponseFunctionCallArgsDone(
                    callId = obj.get("call_id")?.asString ?: "",
                    name = obj.get("name")?.asString ?: "",
                    arguments = obj.get("arguments")?.asString ?: "{}"
                )

                // Response lifecycle
                "response.created",
                "response.in_progress" -> ServerEvent.Unknown(type) // ignore
                "response.done" -> {
                    val resp = obj.getAsJsonObject("response")
                    val status = resp?.get("status")?.asString
                    val statusDetails = resp?.get("status_details")
                    val output = resp?.getAsJsonArray("output")
                    Timber.d("response.done: status=$status, statusDetails=$statusDetails, outputSize=${output?.size()}")
                    ServerEvent.ResponseDone(resp)
                }

                // Error
                "error" -> {
                    val error = obj.getAsJsonObject("error")
                    ServerEvent.Error(error?.get("message")?.asString ?: "Unknown error")
                }

                "rate_limits.updated" -> ServerEvent.RateLimitUpdated(obj)

                // Ignore these GA lifecycle events
                "conversation.item.created",
                "conversation.item.added",
                "input_audio_buffer.committed",
                "response.content_part.added",
                "response.output_item.added",
                "response.output_item.done" -> ServerEvent.Unknown(type)

                else -> {
                    Timber.d("Unknown realtime event: $type")
                    ServerEvent.Unknown(type)
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to parse server event")
            ServerEvent.Error("Parse error: ${e.message}")
        }
    }
}
