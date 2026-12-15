package com.mrcut.editor.voice

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin DSP ported from BongAI for VieNeu v3 Nano:
 * - Windowed-sinc resampler (any SR -> 16 kHz / 24 kHz)
 * - Kaldi 80-mel log fbank (16 kHz, Povey window, 25 ms / 10 ms, pre-emphasis 0.97, mean-norm)
 * - Edge silence trimming & cosine fade
 * - WAV writer + multi-segment WAV stitcher with timing output
 */
object AudioDsp {

    fun resample(input: FloatArray, origSr: Int, targetSr: Int): FloatArray {
        if (origSr == targetSr || input.isEmpty()) return input.copyOf()
        val ratio = targetSr.toDouble() / origSr.toDouble()
        val outLen = max(1, (input.size * ratio).toInt())
        val out = FloatArray(outLen)
        val halfWin = 8
        val cutoff = min(1.0, ratio)
        for (i in 0 until outLen) {
            val srcPos = i / ratio
            val center = srcPos.toInt()
            var sum = 0.0
            var wsum = 0.0
            val lo = max(0, center - halfWin)
            val hi = min(input.size - 1, center + halfWin)
            for (j in lo..hi) {
                val dx = srcPos - j
                val x = dx * cutoff
                val sinc = if (abs(x) < 1e-8) 1.0 else sin(PI * x) / (PI * x)
                val win = 0.5 * (1.0 + cos(PI * dx / (halfWin + 1)))
                val w = sinc * win * cutoff
                sum += input[j] * w
                wsum += w
            }
            out[i] = if (wsum > 1e-9) (sum / wsum).toFloat() else 0f
        }
        return out
    }

    fun kaldiFbank80(wav16k: FloatArray): Pair<FloatArray, Int> {
        val sr = 16000
        val frameLen = 400
        val frameShift = 160
        val fftSize = 512
        val nMels = 80
        if (wav16k.size < frameLen) throw IllegalArgumentException("Âm thanh quá ngắn (< 25ms)")
        val numFrames = 1 + (wav16k.size - frameLen) / frameShift

        val win = FloatArray(frameLen) { n ->
            val h = 0.5 - 0.5 * cos(2.0 * PI * n / (frameLen - 1))
            h.pow(0.85).toFloat()
        }

        val nBins = fftSize / 2 + 1
        fun hzToMel(f: Double) = 1127.0 * ln(1.0 + f / 700.0)
        val melLo = hzToMel(20.0)
        val melHi = hzToMel(sr / 2.0)
        val melStep = (melHi - melLo) / (nMels + 1)
        val fftBinWidth = sr.toDouble() / fftSize
        val melFilters = Array(nMels) { m ->
            val left = melLo + m * melStep
            val center = melLo + (m + 1) * melStep
            val right = melLo + (m + 2) * melStep
            FloatArray(nBins) { k ->
                val mel = hzToMel(k * fftBinWidth)
                val w = when {
                    mel <= left || mel >= right -> 0.0
                    mel <= center -> (mel - left) / (center - left)
                    else -> (right - mel) / (right - center)
                }
                w.toFloat()
            }
        }

        val out = FloatArray(numFrames * nMels)
        val re = FloatArray(fftSize)
        val im = FloatArray(fftSize)
        val mag2 = FloatArray(nBins)
        val mean = DoubleArray(nMels)

        for (f in 0 until numFrames) {
            val offset = f * frameShift
            var dc = 0.0
            for (i in 0 until frameLen) dc += wav16k[offset + i]
            dc /= frameLen
            var prev = (wav16k[offset] - dc).toFloat()
            re[0] = (prev * (1f - 0.97f)) * win[0]
            for (i in 1 until frameLen) {
                val cur = (wav16k[offset + i] - dc).toFloat()
                re[i] = (cur - 0.97f * prev) * win[i]
                prev = cur
            }
            for (i in frameLen until fftSize) re[i] = 0f
            im.fill(0f)

            fft512(re, im)

            for (k in 0 until nBins) mag2[k] = re[k] * re[k] + im[k] * im[k]

            val row = f * nMels
            for (m in 0 until nMels) {
                val filt = melFilters[m]
                var e = 0.0
                for (k in 0 until nBins) {
                    val w = filt[k]
                    if (w > 0f) e += mag2[k] * w
                }
                val v = ln(max(e, 1e-10)).toFloat()
                out[row + m] = v
                mean[m] += v
            }
        }

        for (m in 0 until nMels) mean[m] /= numFrames
        for (f in 0 until numFrames) {
            val row = f * nMels
            for (m in 0 until nMels) out[row + m] = (out[row + m] - mean[m]).toFloat()
        }
        return out to numFrames
    }

    private fun fft512(re: FloatArray, im: FloatArray) {
        val n = 512
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wRe = 1f; var wIm = 0f
                for (k in 0 until half) {
                    val uRe = re[i + k]; val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe; im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe; im[i + k + half] = uIm - vIm
                    val nwRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nwRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    fun trimAndFade(wav: FloatArray, sr: Int, keepSec: Float = 0.03f, fadeSec: Float = 0.015f): FloatArray {
        if (wav.isEmpty()) return wav
        val peak = wav.maxOfOrNull { abs(it) } ?: 0f
        if (peak < 1e-6f) return wav
        val thresh = peak * 0.01f
        val win = max(1, sr / 100)
        var lead = 0
        while (lead + win < wav.size) {
            var s = 0.0
            for (i in lead until lead + win) { val v = wav[i]; s += v * v }
            if (sqrt(s / win) > thresh) break
            lead += win
        }
        var tail = wav.size
        while (tail - win > lead) {
            var s = 0.0
            for (i in tail - win until tail) { val v = wav[i]; s += v * v }
            if (sqrt(s / win) > thresh) break
            tail -= win
        }
        val keep = (keepSec * sr).toInt()
        val a = max(0, lead - keep)
        val b = min(wav.size, tail + keep)
        if (b <= a) return wav
        val out = wav.copyOfRange(a, b)
        val fade = min((fadeSec * sr).toInt(), out.size / 2)
        for (i in 0 until fade) {
            val r = (0.5 - 0.5 * cos(PI * i / fade)).toFloat()
            out[i] *= r
            out[out.size - 1 - i] *= r
        }
        return out
    }

    fun writeWav(file: File, wav: FloatArray, sr: Int): File {
        val dataBytes = wav.size * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()); buf.putInt(36 + dataBytes); buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()); buf.putInt(16); buf.putShort(1); buf.putShort(1)
        buf.putInt(sr); buf.putInt(sr * 2); buf.putShort(2); buf.putShort(16)
        buf.put("data".toByteArray()); buf.putInt(dataBytes)
        for (v in wav) buf.putShort((v.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        file.writeBytes(buf.array())
        return file
    }

    /**
     * Reads a standard 16-bit PCM WAV file into (mono FloatArray, sampleRate).
     */
    fun readWavMono(file: File): Pair<FloatArray, Int> {
        val bytes = file.readBytes()
        if (bytes.size < 44) return FloatArray(0) to 24000
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val channels = bb.getShort(22).toInt().coerceAtLeast(1)
        val sr = bb.getInt(24).coerceAtLeast(8000)
        // Locate "data" chunk
        var pos = 12
        var dataStart = 44
        var dataLen = bytes.size - 44
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val sz = bb.getInt(pos + 4)
            if (id == "data") {
                dataStart = pos + 8
                dataLen = min(sz, bytes.size - dataStart)
                break
            }
            pos += 8 + max(0, sz)
        }
        val sb = ByteBuffer.wrap(bytes, dataStart, dataLen).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = sb.remaining() / channels
        val mono = FloatArray(frames) { f ->
            var sum = 0f
            for (c in 0 until channels) sum += sb.get(f * channels + c)
            (sum / channels) / 32768f
        }
        return mono to sr
    }

    /**
     * Stitches multiple WAV segments into one 24 kHz mono WAV with [gapMs] silence between sentences.
     * Returns list of (startMs, endMs) for each segment.
     */
    fun stitchWavSegments(
        segments: List<File>,
        gapMs: Long,
        outFile: File,
        targetSr: Int = 24_000,
    ): List<Pair<Long, Long>> {
        val timings = mutableListOf<Pair<Long, Long>>()
        val gapSamples = ((gapMs * targetSr) / 1000L).toInt().coerceAtLeast(0)
        val pcmOut = ByteArrayOutputStream()
        var cursorSamples = 0L

        segments.forEachIndexed { idx, f ->
            val (raw, sr) = readWavMono(f)
            val samples = if (sr != targetSr) resample(raw, sr, targetSr) else raw
            val startMs = (cursorSamples * 1000L) / targetSr
            val endMs = ((cursorSamples + samples.size) * 1000L) / targetSr
            timings.add(startMs to max(endMs, startMs + 350L))

            val segBuf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (v in samples) segBuf.putShort((v.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            pcmOut.write(segBuf.array())
            cursorSamples += samples.size

            if (idx < segments.lastIndex && gapSamples > 0) {
                pcmOut.write(ByteArray(gapSamples * 2))
                cursorSamples += gapSamples
            }
        }

        val data = pcmOut.toByteArray()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data.size); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(targetSr); putInt(targetSr * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(data.size)
        }.array()

        outFile.outputStream().use { out ->
            out.write(header)
            out.write(data)
        }
        return timings
    }

    /**
     * Places each synthesized WAV segment at its exact [startMs] timeline offset into a single 24 kHz WAV
     * for 1-tap Auto-Dubbing synced to original subtitle timings.
     */
    fun stitchTimedWavSegments(
        timedSegments: List<Pair<Long, File>>,
        totalDurationMs: Long,
        outFile: File,
        targetSr: Int = 24_000,
    ): Long {
        val loaded = timedSegments.map { (startMs, f) ->
            val (raw, sr) = readWavMono(f)
            val s24 = if (sr != targetSr) resample(raw, sr, targetSr) else raw
            startMs.coerceAtLeast(0L) to s24
        }
        val maxEndSamples = loaded.maxOfOrNull { (st, arr) -> ((st * targetSr) / 1000L).toInt() + arr.size } ?: 0
        val minSamples = ((totalDurationMs.coerceAtLeast(1000L) * targetSr) / 1000L).toInt()
        val totalSamples = max(minSamples, maxEndSamples).coerceAtLeast(targetSr)
        val mix = FloatArray(totalSamples)

        loaded.forEachIndexed { idx, (startMs, arr) ->
            val startIdx = ((startMs * targetSr) / 1000L).toInt().coerceIn(0, totalSamples - 1)
            val nextStartIdx = loaded.getOrNull(idx + 1)?.let { ((it.first * targetSr) / 1000L).toInt() } ?: totalSamples
            val maxLen = min(arr.size, (nextStartIdx - startIdx).coerceAtLeast(targetSr / 3))
            val copyLen = min(maxLen, totalSamples - startIdx)
            for (i in 0 until copyLen) {
                mix[startIdx + i] = (mix[startIdx + i] + arr[i]).coerceIn(-1f, 1f)
            }
        }
        writeWav(outFile, mix, targetSr)
        return (totalSamples * 1000L) / targetSr
    }

    /**
     * Computes Whisper-compatible 80-mel log spectrogram [80, 3000] from a 30-second 16 kHz mono chunk.
     */
    fun whisperLogMel80(wav16k: FloatArray): FloatArray {
        val sr = 16000
        val nFft = 400
        val fftSize = 512
        val hop = 160
        val nMels = 80
        val nFrames = 3000
        val chunkSamples = sr * 30 // 480,000 samples

        val padded = FloatArray(chunkSamples + nFft)
        val copyN = min(wav16k.size, chunkSamples)
        System.arraycopy(wav16k, 0, padded, nFft / 2, copyN)

        val hann = FloatArray(nFft) { n ->
            (0.5 * (1.0 - cos(2.0 * PI * n / nFft))).toFloat()
        }

        // Slaney-like mel filterbank (0..8000 Hz)
        val nBins = fftSize / 2 + 1
        fun hzToMel(f: Double) = 2595.0 * kotlin.math.log10(1.0 + f / 700.0)
        val melLo = hzToMel(0.0)
        val melHi = hzToMel(sr / 2.0)
        val melStep = (melHi - melLo) / (nMels + 1)
        val binHz = sr.toDouble() / fftSize
        val filters = Array(nMels) { m ->
            val l = melLo + m * melStep
            val c = melLo + (m + 1) * melStep
            val r = melLo + (m + 2) * melStep
            FloatArray(nBins) { k ->
                val mel = hzToMel(k * binHz)
                when {
                    mel <= l || mel >= r -> 0f
                    mel <= c -> ((mel - l) / (c - l)).toFloat()
                    else -> ((r - mel) / (r - c)).toFloat()
                }
            }
        }

        val out = FloatArray(nMels * nFrames)
        val re = FloatArray(fftSize)
        val im = FloatArray(fftSize)
        val mag2 = FloatArray(nBins)
        var maxLog = -1e9f

        for (t in 0 until nFrames) {
            val off = t * hop
            for (i in 0 until nFft) re[i] = padded[off + i] * hann[i]
            for (i in nFft until fftSize) re[i] = 0f
            im.fill(0f)
            fft512(re, im)
            for (k in 0 until nBins) mag2[k] = re[k] * re[k] + im[k] * im[k]
            for (m in 0 until nMels) {
                val filt = filters[m]
                var e = 0.0
                for (k in 0 until nBins) {
                    val w = filt[k]
                    if (w > 0f) e += mag2[k] * w
                }
                val v = kotlin.math.log10(max(e, 1e-10)).toFloat()
                out[m * nFrames + t] = v
                if (v > maxLog) maxLog = v
            }
        }

        // Whisper normalization: clamp to max - 8.0, then (x + 4.0) / 4.0
        val floorVal = maxLog - 8.0f
        for (i in out.indices) {
            val clamped = max(out[i], floorVal)
            out[i] = (clamped + 4.0f) / 4.0f
        }
        return out
    }
}
