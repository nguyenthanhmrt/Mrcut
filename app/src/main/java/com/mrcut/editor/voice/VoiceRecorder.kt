package com.mrcut.editor.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Live 24 kHz mono WAV microphone recorder for recording voiceovers directly on the Mrcut timeline.
 */
class VoiceRecorder(private val context: Context) {

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private var recordThread: Thread? = null
    @Volatile private var stopRequested = false
    private var pcmBuffer: ByteArrayOutputStream? = null
    private var sampleRate = 24_000

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (_isRecording.value) return false
        val rates = listOf(24_000, 16_000, 44_100)
        var recorder: AudioRecord? = null
        var chosenRate = 24_000
        var chosenBuf = 4096

        for (sr in rates) {
            val minBuf = AudioRecord.getMinBufferSize(
                sr,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf > 0) {
                val r = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sr,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2,
                    )
                }.getOrNull()
                if (r != null && r.state == AudioRecord.STATE_INITIALIZED) {
                    recorder = r
                    chosenRate = sr
                    chosenBuf = minBuf
                    break
                } else {
                    runCatching { r?.release() }
                }
            }
        }
        val activeRec = recorder ?: return false

        sampleRate = chosenRate
        val out = ByteArrayOutputStream()
        pcmBuffer = out
        stopRequested = false
        _isRecording.value = true
        _elapsedMs.value = 0L
        _amplitude.value = 0f

        val startTime = System.currentTimeMillis()
        recordThread = Thread {
            val buf = ShortArray(chosenBuf / 2)
            val byteBuf = ByteArray(buf.size * 2)
            try {
                activeRec.startRecording()
                while (!stopRequested) {
                    val read = activeRec.read(buf, 0, buf.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        for (i in 0 until read) {
                            val s = buf[i]
                            sumSq += (s / 32768.0) * (s / 32768.0)
                            byteBuf[i * 2] = (s.toInt() and 0xFF).toByte()
                            byteBuf[i * 2 + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
                        }
                        out.write(byteBuf, 0, read * 2)
                        val rms = sqrt(sumSq / read).toFloat()
                        _amplitude.value = (rms * 4.5f).coerceIn(0f, 1f)
                        _elapsedMs.value = System.currentTimeMillis() - startTime
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { activeRec.stop() }
                runCatching { activeRec.release() }
                _amplitude.value = 0f
            }
        }.apply { start() }
        return true
    }

    fun stopAndSave(): Pair<File, Long>? {
        if (!_isRecording.value) return null
        stopRequested = true
        runCatching { recordThread?.join(1500L) }
        recordThread = null
        _isRecording.value = false

        val pcm = pcmBuffer?.toByteArray() ?: return null
        pcmBuffer = null
        if (pcm.size < sampleRate) return null // < 0.5s

        val dir = File(context.filesDir, "voiceovers").apply { mkdirs() }
        val wavFile = File(dir, "mrcut_rec_${System.currentTimeMillis()}.wav")
        val sb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val floats = FloatArray(sb.remaining()) { sb.get(it) / 32768f }
        // Gentle peak normalization
        val peak = floats.maxOfOrNull { abs(it) }?.takeIf { it > 0.02f } ?: 1f
        val gain = (0.85f / peak).coerceAtMost(2.5f)
        for (i in floats.indices) floats[i] = (floats[i] * gain).coerceIn(-1f, 1f)

        AudioDsp.writeWav(wavFile, floats, sampleRate)
        val durationMs = (floats.size * 1000L) / sampleRate
        return wavFile to durationMs
    }

    fun release() {
        stopRequested = true
        runCatching { recordThread?.join(500L) }
        recordThread = null
        _isRecording.value = false
    }
}
