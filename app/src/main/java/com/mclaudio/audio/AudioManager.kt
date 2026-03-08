package com.mclaudio.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudioManager @Inject constructor() {

    companion object {
        // OpenAI Realtime API requires 24kHz 16-bit mono PCM
        const val SAMPLE_RATE = 24000
        const val CHANNEL_IN = AudioFormat.CHANNEL_IN_MONO
        const val CHANNEL_OUT = AudioFormat.CHANNEL_OUT_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val CHUNK_DURATION_MS = 100 // Send audio every 100ms
    }

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    @Volatile
    private var isRecording = false

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying

    private val chunkSize = (SAMPLE_RATE * 2 * CHUNK_DURATION_MS) / 1000 // bytes per chunk

    @SuppressLint("MissingPermission")
    fun startCapture(): Flow<ByteArray> = callbackFlow {
        val bufferSize = maxOf(
            AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_IN, ENCODING),
            chunkSize * 2
        )

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            CHANNEL_IN,
            ENCODING,
            bufferSize
        )

        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            Timber.e("AudioRecord failed to initialize")
            close()
            return@callbackFlow
        }

        audioRecord?.startRecording()
        isRecording = true
        _isCapturing.value = true
        Timber.d("Audio capture started: ${SAMPLE_RATE}Hz PCM16 mono")

        val buffer = ByteArray(chunkSize)

        val captureThread = Thread {
            while (isRecording) {
                val bytesRead = audioRecord?.read(buffer, 0, chunkSize) ?: -1
                if (bytesRead > 0) {
                    trySend(buffer.copyOf(bytesRead))
                }
            }
        }
        captureThread.start()

        awaitClose {
            isRecording = false
            captureThread.join(1000)
            stopCapture()
        }
    }

    fun stopCapture() {
        isRecording = false
        _isCapturing.value = false
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (e: Exception) {
            Timber.e(e, "Error stopping audio capture")
        }
        audioRecord = null
    }

    fun initPlayback() {
        val bufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_OUT, ENCODING)
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(CHANNEL_OUT)
                    .setEncoding(ENCODING)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack?.play()
        _isPlaying.value = true
        Timber.d("Audio playback initialized: ${SAMPLE_RATE}Hz PCM16 mono")
    }

    fun playAudioChunk(base64Audio: String) {
        if (audioTrack == null) initPlayback()

        try {
            val pcmData = Base64.decode(base64Audio, Base64.DEFAULT)
            audioTrack?.write(pcmData, 0, pcmData.size)
        } catch (e: Exception) {
            Timber.e(e, "Error playing audio chunk")
        }
    }

    fun stopPlayback() {
        _isPlaying.value = false
        try {
            audioTrack?.stop()
            audioTrack?.flush()
        } catch (e: Exception) {
            Timber.e(e, "Error stopping playback")
        }
    }

    fun interruptPlayback() {
        // Called when user starts speaking while response is playing
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play() // Ready for next response
            Timber.d("Playback interrupted (user speaking)")
        } catch (e: Exception) {
            Timber.e(e, "Error interrupting playback")
        }
    }

    fun release() {
        stopCapture()
        try {
            audioTrack?.release()
        } catch (e: Exception) {
            Timber.e(e, "Error releasing AudioTrack")
        }
        audioTrack = null
        _isPlaying.value = false
    }
}
