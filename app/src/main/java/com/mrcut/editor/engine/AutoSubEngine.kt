package com.mrcut.editor.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Base64
import com.mrcut.editor.voice.AudioDsp
import com.mrcut.editor.voice.ModelDownloadProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.max
import kotlin.math.min

enum class AutoSubMode(val label: String) {
    WHISPER_OFFLINE("⚡ Whisper Offline"),
    GEMINI_AUDIO("✨ Gemini Audio"),
    CLOUD_API("☁️ Groq / OpenAI"),
}

enum class CloudAsrProvider(val label: String, val endpoint: String, val model: String) {
    GROQ("Groq (Siêu nhanh · Miễn phí)", "https://api.groq.com/openai/v1/audio/transcriptions", "whisper-large-v3-turbo"),
    OPENAI("OpenAI Whisper", "https://api.openai.com/v1/audio/transcriptions", "whisper-1"),
}

enum class WhisperModelTier(
    val label: String,
    val dirName: String,
    val repoUrl: String,
    val approxMb: Int,
    val encEstBytes: Long,
    val decEstBytes: Long,
) {
    TINY(
        label = "Tiny (~55 MB · Nhanh)",
        dirName = "whisper_tiny",
        repoUrl = "https://huggingface.co/onnx-community/whisper-tiny/resolve/main/",
        approxMb = 55,
        encEstBytes = 10_000_000L,
        decEstBytes = 44_000_000L,
    ),
    BASE(
        label = "Base (~105 MB · Chuẩn hơn)",
        dirName = "whisper_base",
        repoUrl = "https://huggingface.co/onnx-community/whisper-base/resolve/main/",
        approxMb = 105,
        encEstBytes = 22_000_000L,
        decEstBytes = 82_000_000L,
    ),
}

/**
 * Manages on-demand download of quantized Whisper Tiny (~55 MB) or Base (~105 MB) ONNX from Hugging Face.
 */
object WhisperModels {
    val progress = MutableStateFlow(ModelDownloadProgress())

    fun filesFor(tier: WhisperModelTier): List<Pair<String, Pair<String, Long>>> = listOf(
        "onnx/encoder_model_quantized.onnx" to ("encoder_model_quantized.onnx" to tier.encEstBytes),
        "onnx/decoder_model_quantized.onnx" to ("decoder_model_quantized.onnx" to tier.decEstBytes),
        "tokenizer.json" to ("tokenizer.json" to 2_500_000L),
    )

    fun dir(ctx: Context, tier: WhisperModelTier = WhisperModelTier.TINY): File =
        File(ctx.filesDir, tier.dirName).apply { mkdirs() }

    fun file(ctx: Context, localName: String, tier: WhisperModelTier = WhisperModelTier.TINY): File =
        File(dir(ctx, tier), localName)

    fun isReady(ctx: Context, tier: WhisperModelTier = WhisperModelTier.TINY): Boolean =
        filesFor(tier).all { (_, pair) ->
            file(ctx, pair.first, tier).let { it.exists() && it.length() > 1000 }
        }

    suspend fun download(ctx: Context, tier: WhisperModelTier = WhisperModelTier.TINY) = withContext(Dispatchers.IO) {
        val allFiles = filesFor(tier)
        val missing = allFiles.filter { (_, pair) -> !file(ctx, pair.first, tier).let { it.exists() && it.length() > 1000 } }
        if (missing.isEmpty()) return@withContext
        val estTotal = missing.sumOf { it.second.second }
        var finished = 0L
        progress.value = ModelDownloadProgress(true, "Tải Whisper ${tier.name} ONNX", 0, estTotal)
        try {
            for ((idx, entry) in missing.withIndex()) {
                val remotePath = entry.first
                val (localName, est) = entry.second
                val dst = file(ctx, localName, tier)
                val part = File(dir(ctx, tier), "$localName.part")
                downloadFile(tier.repoUrl + remotePath, part) { got, contentLen ->
                    val realLen = contentLen.takeIf { it > 0 } ?: est
                    progress.value = ModelDownloadProgress(
                        active = true,
                        label = "Tải Whisper ${tier.name} (${idx + 1}/${missing.size}: $localName)",
                        doneBytes = finished + got,
                        totalBytes = maxOf(estTotal, finished + realLen),
                    )
                }
                if (!part.renameTo(dst)) {
                    part.copyTo(dst, overwrite = true)
                    part.delete()
                }
                finished += dst.length()
            }
            progress.value = ModelDownloadProgress(active = false)
        } catch (e: Throwable) {
            progress.value = ModelDownloadProgress(active = false, error = e.message ?: "Lỗi tải Whisper")
            throw e
        }
    }

    private fun downloadFile(urlStr: String, dest: File, onProgress: (Long, Long) -> Unit) {
        var currentUrl = urlStr
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mrcut/1.3 Android")
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: throw IOException("Redirect rỗng")
                conn.disconnect()
                currentUrl = URL(URL(currentUrl), loc).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IOException("HTTP $code khi tải Whisper")
            }
            val totalLen = conn.contentLengthLong
            var got = 0L
            var lastEmit = 0L
            try {
                conn.inputStream.use { inp ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 160L) {
                                lastEmit = now
                                onProgress(got, totalLen)
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            onProgress(got, totalLen)
            return
        }
        throw IOException("Quá nhiều chuyển hướng")
    }
}

/**
 * Dual-mode Auto-Sub engine:
 * 1. Offline Whisper Tiny ONNX (CPU, 99 languages, zero API key)
 * 2. Cloud Groq Whisper-large-v3-turbo / OpenAI Whisper-1 (ultra-fast & ultra-accurate)
 */
object AutoSubEngine {

    private const val TOKEN_SOT = 50258
    private const val TOKEN_EOT = 50257
    private const val TOKEN_TRANSCRIBE = 50359
    private const val TOKEN_NO_TIMESTAMPS = 50363
    private const val TOKEN_TIMESTAMP_BEGIN = 50364

    private val LANG_TOKENS = mapOf(
        "en" to 50259,
        "zh" to 50260,
        "zh-CN" to 50260,
        "fr" to 50265,
        "ja" to 50266,
        "ko" to 50264,
        "vi" to 50278,
        "th" to 50289,
    )

    private var cachedVocab: Map<Int, String>? = null
    private var loadedTier: WhisperModelTier? = null
    private var encSession: OrtSession? = null
    private var decSession: OrtSession? = null

    fun closeOffline() {
        runCatching { encSession?.close() }; encSession = null
        runCatching { decSession?.close() }; decSession = null
        loadedTier = null
    }

    /**
     * Mode 1: Offline Whisper Tiny/Base ONNX with Energy VAD (skips silence/music) + Hallucination Filter.
     */
    suspend fun transcribeOfflineWhisper(
        ctx: Context,
        pcm16k: FloatArray,
        sourceLang: TranslateLang,
        tier: WhisperModelTier = WhisperModelTier.TINY,
        onProgress: (String) -> Unit,
    ): List<SubtitleCue> = withContext(Dispatchers.Default) {
        if (!WhisperModels.isReady(ctx, tier)) {
            throw IOException("Chưa tải gói Whisper ${tier.name} (~${tier.approxMb} MB). Bấm 'Tải ngay' trước.")
        }
        if (pcm16k.size < 4000) {
            throw IOException("Video không có âm thanh hoặc quá ngắn.")
        }

        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            val cores = Runtime.getRuntime().availableProcessors()
            setIntraOpNumThreads(min(6, max(4, cores - 2)))
            addConfigEntry("session.intra_op.allow_spinning", "1")
        }
        if (encSession == null || loadedTier != tier) {
            closeOffline()
            withContext(Dispatchers.Main) { onProgress("Đang nạp mô hình Whisper ${tier.name} ONNX…") }
            encSession = env.createSession(WhisperModels.file(ctx, "encoder_model_quantized.onnx", tier).absolutePath, opts)
            decSession = env.createSession(WhisperModels.file(ctx, "decoder_model_quantized.onnx", tier).absolutePath, opts)
            cachedVocab = null
            loadedTier = tier
        }
        val vocab = loadVocab(ctx, tier)

        // Energy VAD: isolate real speech regions (<= 28s each) to eliminate music/silence hallucinations
        val speechRegions = detectSpeechRegions(pcm16k)
        val cues = mutableListOf<SubtitleCue>()

        for ((idx, region) in speechRegions.withIndex()) {
            val (startSample, endSample) = region
            withContext(Dispatchers.Main) {
                onProgress("Whisper ${tier.name} đang nghe đoạn ${idx + 1}/${speechRegions.size}…")
            }
            val chunkPcm = pcm16k.copyOfRange(startSample, endSample)
            val chunkOffsetMs = (startSample * 1000L) / 16_000L
            val chunkDurMs = ((endSample - startSample) * 1000L) / 16_000L

            val mel = AudioDsp.whisperLogMel80(chunkPcm)
            val tokens = runWhisperChunk(env, mel, sourceLang)
            val chunkCues = decodeTokensToCues(tokens, vocab, chunkOffsetMs, chunkDurMs)
            cues.addAll(chunkCues)
        }

        val cleaned = filterHallucinations(cues)
        if (cleaned.isEmpty()) {
            throw IOException("Không nhận diện được lời nói trong video. Hãy thử Whisper Base hoặc Groq API.")
        }
        cleaned
    }

    /**
     * Adaptive Energy VAD: detects active speech segments in 16 kHz PCM and packs them into <=28s chunks.
     */
    internal fun detectSpeechRegions(pcm16k: FloatArray): List<Pair<Int, Int>> {
        val sr = 16_000
        val maxChunkSamples = sr * 28
        if (pcm16k.size <= sr * 3) return listOf(0 to pcm16k.size)

        val frameLen = 480 // 30 ms
        val nFrames = pcm16k.size / frameLen
        if (nFrames <= 2) return listOf(0 to pcm16k.size)

        val rms = FloatArray(nFrames) { f ->
            val off = f * frameLen
            var sum = 0.0
            for (i in 0 until frameLen) {
                val v = pcm16k[off + i]
                sum += v * v
            }
            kotlin.math.sqrt(sum / frameLen).toFloat()
        }
        val sorted = rms.copyOf().apply { sort() }
        val noiseFloor = sorted[(nFrames * 0.20f).toInt().coerceIn(0, nFrames - 1)]
        val peak = sorted[(nFrames * 0.95f).toInt().coerceIn(0, nFrames - 1)]
        if (peak < 0.005f) return listOf(0 to min(pcm16k.size, maxChunkSamples))

        val threshold = max(noiseFloor * 2.2f, peak * 0.12f).coerceAtMost(peak * 0.5f)
        val rawSegments = mutableListOf<Pair<Int, Int>>()
        var inSpeech = false
        var segStart = 0
        var silenceRun = 0
        val maxGapFrames = 16 // ~480 ms

        for (f in 0 until nFrames) {
            if (rms[f] >= threshold) {
                if (!inSpeech) {
                    inSpeech = true
                    segStart = f
                }
                silenceRun = 0
            } else if (inSpeech) {
                silenceRun++
                if (silenceRun >= maxGapFrames) {
                    val segEnd = (f - silenceRun + 1).coerceAtLeast(segStart + 1)
                    rawSegments.add((segStart * frameLen) to (segEnd * frameLen))
                    inSpeech = false
                    silenceRun = 0
                }
            }
        }
        if (inSpeech) {
            rawSegments.add((segStart * frameLen) to pcm16k.size)
        }
        if (rawSegments.isEmpty()) {
            // Fallback fixed 28s windows
            val fallback = mutableListOf<Pair<Int, Int>>()
            var pos = 0
            while (pos < pcm16k.size) {
                val end = min(pcm16k.size, pos + maxChunkSamples)
                fallback.add(pos to end)
                pos = end
            }
            return fallback
        }

        // Pad 180ms around speech & pack into <= 28s chunks
        val pad = (sr * 0.18f).toInt()
        val packed = mutableListOf<Pair<Int, Int>>()
        var curStart = (rawSegments[0].first - pad).coerceAtLeast(0)
        var curEnd = (rawSegments[0].second + pad).coerceAtMost(pcm16k.size)

        for (i in 1 until rawSegments.size) {
            val nextS = (rawSegments[i].first - pad).coerceAtLeast(0)
            val nextE = (rawSegments[i].second + pad).coerceAtMost(pcm16k.size)
            if (nextE - curStart <= maxChunkSamples) {
                curEnd = max(curEnd, nextE)
            } else {
                // Split curStart..curEnd if > maxChunkSamples
                var p = curStart
                while (p < curEnd) {
                    val e = min(curEnd, p + maxChunkSamples)
                    packed.add(p to e)
                    p = e
                }
                curStart = nextS
                curEnd = nextE
            }
        }
        var p = curStart
        while (p < curEnd) {
            val e = min(curEnd, p + maxChunkSamples)
            packed.add(p to e)
            p = e
        }
        return packed
    }

    private val phantomPhrases = setOf(
        "thank you for watching",
        "thanks for watching",
        "subscribe",
        "please subscribe",
        "subtitles by",
        "amara.org",
        "cảm ơn các bạn đã xem",
        "hãy đăng ký kênh",
        "đăng ký kênh",
        "hẹn gặp lại các bạn",
        "...",
    )

    /**
     * Removes classic Whisper phantom hallucinations & consecutive repetition loops.
     */
    internal fun filterHallucinations(cues: List<SubtitleCue>): List<SubtitleCue> {
        val out = mutableListOf<SubtitleCue>()
        var lastNorm = ""
        for (cue in cues) {
            val text = cue.text.replace(Regex("\\s+"), " ").trim()
            if (text.length < 2) continue
            val norm = text.lowercase().trim('.', '!', '?', ',', ' ')
            if (norm in phantomPhrases) continue
            // Reject identical consecutive duplicates
            if (norm == lastNorm) continue
            // Reject severe word repetition loops (e.g. "la la la la la")
            val words = norm.split(' ').filter { it.isNotEmpty() }
            if (words.size >= 5) {
                val uniqueRatio = words.toSet().size.toFloat() / words.size.toFloat()
                if (uniqueRatio < 0.34f) continue
            }
            out.add(cue.copy(text = text))
            lastNorm = norm
        }
        return out
    }

    private fun runWhisperChunk(
        env: OrtEnvironment,
        mel: FloatArray,
        sourceLang: TranslateLang,
    ): List<Int> {
        val enc = encSession!!
        val dec = decSession!!
        val encInName = enc.inputNames.first()

        val hidden: FloatArray
        val hiddenShape: LongArray
        OnnxTensor.createTensor(env, FloatBuffer.wrap(mel), longArrayOf(1, 80, 3000)).use { tMel ->
            enc.run(mapOf(encInName to tMel)).use { res ->
                val t = res[0] as OnnxTensor
                hiddenShape = t.info.shape
                val fb = t.floatBuffer
                hidden = FloatArray(fb.remaining()).also { fb.get(it) }
            }
        }

        val prompt = mutableListOf(TOKEN_SOT)
        val langTok = LANG_TOKENS[sourceLang.code] ?: LANG_TOKENS["vi"]!!
        prompt.add(langTok)
        prompt.add(TOKEN_TRANSCRIBE)

        val generated = mutableListOf<Int>()
        val maxNewTokens = 128

        OnnxTensor.createTensor(env, FloatBuffer.wrap(hidden), hiddenShape).use { tHidden ->
            val decInputs = dec.inputNames
            val idsName = decInputs.firstOrNull { it.contains("input_ids") } ?: decInputs.first()
            val encName = decInputs.firstOrNull { it.contains("encoder") } ?: decInputs.last()

            for (step in 0 until maxNewTokens) {
                val seq = LongArray(prompt.size) { prompt[it].toLong() }
                val nextTok = OnnxTensor.createTensor(env, LongBuffer.wrap(seq), longArrayOf(1, seq.size.toLong())).use { tIds ->
                    dec.run(mapOf(idsName to tIds, encName to tHidden)).use { res ->
                        val logitsTensor = res[0] as OnnxTensor
                        val shape = logitsTensor.info.shape // [1, seqLen, vocabSize]
                        val vocabSize = shape.last().toInt()
                        val lastOffset = (seq.size - 1) * vocabSize
                        val fb = logitsTensor.floatBuffer
                        var bestId = TOKEN_EOT
                        var bestVal = Float.NEGATIVE_INFINITY
                        for (v in 0 until vocabSize) {
                            val score = fb.get(lastOffset + v)
                            if (score > bestVal) {
                                bestVal = score
                                bestId = v
                            }
                        }
                        bestId
                    }
                }
                if (nextTok == TOKEN_EOT) break
                // Prevent infinite repetition loops
                if (generated.size >= 4 && generated.takeLast(4).all { it == nextTok }) break
                prompt.add(nextTok)
                generated.add(nextTok)
            }
        }
        return generated
    }

    private fun decodeTokensToCues(
        tokens: List<Int>,
        vocab: Map<Int, String>,
        chunkOffsetMs: Long,
        chunkDurMs: Long,
    ): List<SubtitleCue> {
        val result = mutableListOf<SubtitleCue>()
        var segStartMs: Long? = null
        val textBuf = StringBuilder()

        fun flushSegment(endMs: Long) {
            val clean = decodeByteLevelBpe(textBuf.toString()).trim()
            if (clean.isNotEmpty()) {
                val s = chunkOffsetMs + (segStartMs ?: 0L)
                val e = chunkOffsetMs + endMs.coerceAtLeast((segStartMs ?: 0L) + 400L)
                result.add(SubtitleCue(clean, s, e))
            }
            textBuf.clear()
        }

        for (tok in tokens) {
            if (tok >= TOKEN_TIMESTAMP_BEGIN) {
                val tsMs = ((tok - TOKEN_TIMESTAMP_BEGIN) * 20L).coerceIn(0L, chunkDurMs)
                if (segStartMs == null) {
                    segStartMs = tsMs
                } else if (textBuf.isNotEmpty()) {
                    flushSegment(tsMs)
                    segStartMs = tsMs
                } else {
                    segStartMs = tsMs
                }
            } else if (tok < TOKEN_EOT) {
                vocab[tok]?.let { textBuf.append(it) }
            }
        }

        if (textBuf.isNotEmpty()) {
            flushSegment(chunkDurMs)
        }

        // If Whisper emitted text without timestamp tokens, split proportionally across chunk
        if (result.size == 1 && result[0].text.length > 70) {
            val lines = SubtitleEngine.splitScriptIntoLines(result[0].text, maxCharsPerLine = 52)
            return SubtitleEngine.distributeLinesOnTimeline(lines, chunkOffsetMs, chunkDurMs)
        }
        return result
    }

    private fun loadVocab(ctx: Context, tier: WhisperModelTier): Map<Int, String> {
        cachedVocab?.let { return it }
        val raw = WhisperModels.file(ctx, "tokenizer.json", tier).readText()
        val root = JSONObject(raw)
        val vocabObj = root.getJSONObject("model").getJSONObject("vocab")
        val map = HashMap<Int, String>(52_000)
        val keys = vocabObj.keys()
        while (keys.hasNext()) {
            val tokenStr = keys.next()
            map[vocabObj.getInt(tokenStr)] = tokenStr
        }
        cachedVocab = map
        return map
    }

    /** Reverses GPT-2 / Whisper byte-level BPE unicode mapping back to UTF-8 text. */
    private fun decodeByteLevelBpe(raw: String): String {
        val bytes = ByteArray(raw.length)
        var n = 0
        for (ch in raw) {
            val b = bpeCharToByte[ch]
            if (b != null) {
                bytes[n++] = b.toByte()
            } else {
                val utf8 = ch.toString().toByteArray(Charsets.UTF_8)
                return raw.replace('Ġ', ' ').replace('Ċ', '\n')
            }
        }
        return String(bytes, 0, n, Charsets.UTF_8)
    }

    private val bpeCharToByte: Map<Char, Int> by lazy {
        val bs = mutableListOf<Int>()
        for (i in 33..126) bs.add(i)
        for (i in 161..172) bs.add(i)
        for (i in 174..255) bs.add(i)
        val cs = bs.toMutableList()
        var n = 0
        for (b in 0..255) {
            if (b !in bs) {
                bs.add(b)
                cs.add(256 + n)
                n++
            }
        }
        val map = HashMap<Char, Int>(256)
        for (i in bs.indices) map[cs[i].toChar()] = bs[i]
        map
    }

    /**
     * Mode 2: Cloud Groq Whisper-large-v3-turbo / OpenAI Whisper-1 multipart transcription.
     */
    suspend fun transcribeCloudApi(
        wavFile: File,
        provider: CloudAsrProvider,
        apiKey: String,
        sourceLang: TranslateLang,
        modelOverride: String? = null,
    ): List<SubtitleCue> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) throw IOException("Vui lòng nhập API Key (${provider.label})")
        val activeModel = modelOverride?.trim()?.takeIf { it.isNotEmpty() } ?: provider.model

        val boundary = "----MrcutBoundary${System.currentTimeMillis()}"
        val conn = (URL(provider.endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $cleanKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        try {
            DataOutputStream(conn.outputStream).use { out ->
                fun writeField(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.writeBytes("\r\n")
                }

                writeField("model", activeModel)
                writeField("response_format", "verbose_json")
                if (sourceLang != TranslateLang.AUTO) {
                    writeField("language", sourceLang.code.substringBefore('-'))
                }

                // File part
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n")
                out.writeBytes("Content-Type: audio/wav\r\n\r\n")
                FileInputStream(wavFile).use { fis ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val r = fis.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                    }
                }
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException("Lỗi API ($code): ${body.take(160)}")
            }

            filterHallucinations(parseVerboseJsonSegments(body))
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Mode 3: 1-Key Gemini Audio direct transcription (understands Vietnamese/Chinese/English/Japanese/Korean natively).
     */
    suspend fun transcribeGeminiAudio(
        wavFile: File,
        apiKey: String,
        model: String = "gemini-2.5-flash",
        sourceLang: TranslateLang = TranslateLang.AUTO,
    ): List<SubtitleCue> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) throw IOException("Vui lòng nhập Gemini API Key")
        val rawBytes = wavFile.readBytes()
        if (rawBytes.size > 16 * 1024 * 1024) {
            throw IOException("File âm thanh vượt quá 16 MB cho Gemini Audio. Hãy cắt ngắn video hoặc dùng Groq/Whisper.")
        }
        val b64 = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
        val langHint = if (sourceLang == TranslateLang.AUTO) "tự động nhận diện ngôn ngữ nói" else "ngôn ngữ chính là ${sourceLang.label}"
        val prompt = """
            Nghe kỹ đoạn âm thanh này ($langHint) và chép lại lời thoại thành phụ đề có mốc thời gian chính xác theo mili-giây.
            Quy tắc:
            - Chỉ ghi lại lời nói thật, bỏ qua nhạc nền và khoảng lặng.
            - Chia thành các câu ngắn tự nhiên (mỗi câu 1–4 giây).
            - CHỈ trả về JSON hợp lệ dạng: {"segments":[{"s":1000,"e":3500,"t":"nội dung câu"},...]}
        """.trimIndent()

        val payload = JSONObject().apply {
            put(
                "contents",
                org.json.JSONArray().put(
                    JSONObject().put(
                        "parts",
                        org.json.JSONArray().apply {
                            put(JSONObject().put("text", prompt))
                            put(
                                JSONObject().put(
                                    "inlineData",
                                    JSONObject().put("mimeType", "audio/wav").put("data", b64),
                                )
                            )
                        },
                    )
                ),
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.1)
                    put("responseMimeType", "application/json")
                },
            )
        }

        val safeModel = model.removePrefix("models/").ifBlank { "gemini-2.5-flash" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${java.net.URLEncoder.encode(safeModel, "UTF-8")}:generateContent?key=${java.net.URLEncoder.encode(cleanKey, "UTF-8")}"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("Lỗi Gemini Audio ($code): ${body.take(150)}")

            val textOut = JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val arr = JSONObject(textOut).optJSONArray("segments") ?: return@withContext emptyList()
            val list = mutableListOf<SubtitleCue>()
            for (i in 0 until arr.length()) {
                val seg = arr.getJSONObject(i)
                val t = seg.optString("t", seg.optString("text", "")).trim()
                val s = seg.optLong("s", (seg.optDouble("start", 0.0) * 1000.0).toLong()).coerceAtLeast(0L)
                val e = seg.optLong("e", (seg.optDouble("end", 0.0) * 1000.0).toLong()).coerceAtLeast(s + 350L)
                if (t.isNotEmpty()) list.add(SubtitleCue(t, s, e))
            }
            filterHallucinations(list)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseVerboseJsonSegments(rawJson: String): List<SubtitleCue> {
        val root = JSONObject(rawJson)
        val segments = root.optJSONArray("segments")
        if (segments != null && segments.length() > 0) {
            val list = mutableListOf<SubtitleCue>()
            for (i in 0 until segments.length()) {
                val seg = segments.getJSONObject(i)
                val text = seg.optString("text", "").trim()
                val startMs = (seg.optDouble("start", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val endMs = (seg.optDouble("end", 0.0) * 1000.0).toLong().coerceAtLeast(startMs + 300L)
                if (text.isNotEmpty()) {
                    list.add(SubtitleCue(text, startMs, endMs))
                }
            }
            if (list.isNotEmpty()) return list
        }
        val fullText = root.optString("text", "").trim()
        if (fullText.isEmpty()) return emptyList()
        val lines = SubtitleEngine.splitScriptIntoLines(fullText, maxCharsPerLine = 52)
        return SubtitleEngine.distributeLinesOnTimeline(lines, 0L, (lines.size * 2200L))
    }
}
