package com.mrcut.editor.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max

/**
 * Extracts compact normalized amplitude waveform bars (0f..1f) from any audio URI for timeline rendering.
 */
object WaveformExtractor {

    private val cache = ConcurrentHashMap<String, List<Float>>()

    suspend fun extractBars(context: Context, uriString: String, barCount: Int = 72): List<Float> =
        withContext(Dispatchers.IO) {
            cache[uriString]?.let { return@withContext it }
            val bars = runCatching { decodePeaks(context, Uri.parse(uriString), barCount) }
                .getOrElse { emptyList() }
            if (bars.isNotEmpty()) cache[uriString] = bars
            bars
        }

    private fun decodePeaks(context: Context, uri: Uri, barCount: Int): List<Float> {
        val ex = MediaExtractor()
        try {
            if (uri.scheme == "file" && uri.path != null) ex.setDataSource(uri.path!!)
            else ex.setDataSource(context, uri, null)

            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return emptyList()
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return emptyList()
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()

            val pcm = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            val maxBytes = 24_000 * 2 * 60 // up to ~60s decoded for waveform
            var inDone = false
            var outDone = false
            try {
                while (!outDone && pcm.size() < maxBytes) {
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(8_000L)
                        if (i >= 0) {
                            val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inDone = true
                            } else {
                                codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 8_000L)
                    if (o >= 0) {
                        if (info.size > 0) {
                            val b = codec.getOutputBuffer(o)!!
                            val arr = ByteArray(info.size)
                            b.position(info.offset)
                            b.get(arr)
                            pcm.write(arr)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }

            val raw = pcm.toByteArray()
            if (raw.size < 64) return emptyList()
            val sb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val total = sb.remaining()
            val step = max(1, total / barCount)
            val peaks = MutableList(barCount) { 0.1f }
            var globalMax = 1f
            for (b in 0 until barCount) {
                val start = b * step
                val end = minOf(total, start + step)
                var localMax = 0f
                var idx = start
                while (idx < end) {
                    val v = abs(sb.get(idx).toFloat())
                    if (v > localMax) localMax = v
                    idx += max(1, (end - start) / 64)
                }
                peaks[b] = localMax
                if (localMax > globalMax) globalMax = localMax
            }
            return peaks.map { (it / globalMax).coerceIn(0.12f, 1f) }
        } finally {
            runCatching { ex.release() }
        }
    }
}
