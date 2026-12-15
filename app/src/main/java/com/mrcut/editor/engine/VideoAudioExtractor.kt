package com.mrcut.editor.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.mrcut.editor.model.MrcutProject
import com.mrcut.editor.voice.AudioDsp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

data class ExtractedAudio(
    val wavFile: File,
    val pcm16k: FloatArray,
    val durationMs: Long,
)

/**
 * Extracts and concatenates timeline clips' audio into a single 16 kHz mono WAV + FloatArray
 * for both Offline Whisper ONNX and Groq/OpenAI Whisper API Auto-Sub.
 */
object VideoAudioExtractor {

    const val TARGET_SR = 16_000

    suspend fun extractTimelineAudio(
        context: Context,
        project: MrcutProject,
        maxSeconds: Int = 300,
    ): ExtractedAudio = withContext(Dispatchers.IO) {
        val allSamples = ArrayList<Float>()
        val maxSamples = maxSeconds * TARGET_SR

        for (clip in project.clips) {
            if (allSamples.size >= maxSamples) break
            val uri = Uri.parse(clip.uriString)
            val decoded = runCatching {
                decodeClipRange16k(context, uri, clip.trimStartMs, clip.trimEndMs, clip.speed)
            }.getOrNull()

            if (decoded != null && decoded.isNotEmpty()) {
                val takeN = min(decoded.size, maxSamples - allSamples.size)
                for (i in 0 until takeN) allSamples.add(decoded[i])
            } else {
                // Keep timeline alignment with silence if clip has no audio track
                val silenceN = min(((clip.effectiveDurationMs * TARGET_SR) / 1000L).toInt(), maxSamples - allSamples.size)
                for (i in 0 until silenceN) allSamples.add(0f)
            }
        }

        val pcm = FloatArray(allSamples.size) { allSamples[it] }
        val cacheDir = File(context.cacheDir, "autosub").apply { mkdirs() }
        val wavFile = File(cacheDir, "mrcut_extract_${System.currentTimeMillis()}.wav")
        AudioDsp.writeWav(wavFile, pcm, TARGET_SR)
        val durMs = (pcm.size * 1000L) / TARGET_SR
        ExtractedAudio(wavFile, pcm, durMs)
    }

    private fun decodeClipRange16k(
        context: Context,
        uri: Uri,
        trimStartMs: Long,
        trimEndMs: Long,
        speed: Float,
    ): FloatArray {
        val ex = MediaExtractor()
        try {
            if (uri.scheme == "file" && uri.path != null) {
                ex.setDataSource(uri.path!!)
            } else {
                ex.setDataSource(context, uri, null)
            }
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return FloatArray(0)

            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return FloatArray(0)

            if (trimStartMs > 0L) {
                ex.seekTo(trimStartMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()

            val pcmBytes = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            val endUs = trimEndMs * 1000L
            val startUs = trimStartMs * 1000L
            var inDone = false
            var outDone = false

            try {
                while (!outDone) {
                    if (!inDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val sampleTime = ex.sampleTime
                            if (sampleTime < 0 || (endUs > 0 && sampleTime > endUs)) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inDone = true
                            } else {
                                val n = ex.readSampleData(codec.getInputBuffer(inIdx)!!, 0)
                                if (n < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inDone = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, n, sampleTime, 0)
                                    ex.advance()
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            codec.outputFormat.let {
                                sr = it.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                ch = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        outIdx >= 0 -> {
                            if (info.size > 0 && info.presentationTimeUs >= startUs - 30_000L) {
                                val b = codec.getOutputBuffer(outIdx)!!
                                val arr = ByteArray(info.size)
                                b.position(info.offset)
                                b.get(arr)
                                pcmBytes.write(arr)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                outDone = true
                            }
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }

            val raw = pcmBytes.toByteArray()
            if (raw.size < 4) return FloatArray(0)
            val sb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val frames = sb.remaining() / ch.coerceAtLeast(1)
            val mono = FloatArray(frames) { f ->
                var s = 0f
                for (c in 0 until ch) s += sb.get(f * ch + c)
                (s / ch) / 32768f
            }
            val effectiveTargetSr = (TARGET_SR / speed.coerceIn(0.25f, 4.0f)).toInt().coerceIn(4000, 64000)
            return AudioDsp.resample(mono, sr, effectiveTargetSr)
        } finally {
            runCatching { ex.release() }
        }
    }
}
