package com.mrcut.editor.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import java.util.zip.ZipFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class NanoVoiceData(
    val name: String,
    val description: String = "",
    val cloned: Boolean = false,
    val speakerEmb: FloatArray,
    val style: FloatArray,
)

data class NanoVoiceSummary(
    val id: String,
    val name: String,
    val description: String,
    val cloned: Boolean,
)

/**
 * Offline VieNeu-TTS v3 Nano engine (ONNX Runtime CPU) + instant MP3/M4A/WAV voice cloning
 * ported from BongAI.
 */
object VieNeuNano {
    const val SAMPLE_RATE = 24_000
    const val CLONED_ID = "__cloned__"

    private var env: OrtEnvironment? = null
    private var sText: OrtSession? = null
    private var sDur: OrtSession? = null
    private var sVe: OrtSession? = null
    private var sDec: OrtSession? = null

    private var vocab: Map<Char, Int> = emptyMap()
    private var bos = 1
    private var eos = 2
    private var pad = 0
    private var fps = 15.625f
    private var group = 6
    private var refMaxFrames = 140

    private lateinit var nullSpk: FloatArray
    private lateinit var nullStyle: FloatArray
    private lateinit var nullCtx: FloatArray
    private var nullCtxLen = 2
    private lateinit var latMean: FloatArray
    private lateinit var latStd: FloatArray
    private var latScale = 0.25f

    private val lock = Any()
    @Volatile private var presets: Map<String, NanoVoiceData>? = null

    private fun clonedFile(ctx: Context) = File(NanoModels.dir(ctx), "cloned_voice.json")

    fun hasClonedVoice(ctx: Context): Boolean = clonedFile(ctx).exists()

    private fun loadClonedVoice(ctx: Context): NanoVoiceData? = runCatching {
        val f = clonedFile(ctx)
        if (!f.exists()) return@runCatching null
        val o = JSONObject(f.readText())
        val spkArr = o.getJSONArray("speakerEmb")
        val spk = FloatArray(spkArr.length()) { spkArr.getDouble(it).toFloat() }
        val stArr = o.getJSONArray("style")
        val style = FloatArray(stArr.length()) { stArr.getDouble(it).toFloat() }
        NanoVoiceData(
            name = o.optString("name", "Giọng clone của tôi"),
            description = o.optString("description", "Clone từ âm thanh trên máy"),
            cloned = true,
            speakerEmb = spk,
            style = style,
        )
    }.getOrNull()

    private fun saveClonedVoice(ctx: Context, data: NanoVoiceData) {
        val o = JSONObject().apply {
            put("name", data.name)
            put("description", data.description)
            put("cloned", true)
            put("speakerEmb", JSONArray().apply { data.speakerEmb.forEach { put(it.toDouble()) } })
            put("style", JSONArray().apply { data.style.forEach { put(it.toDouble()) } })
        }
        clonedFile(ctx).writeText(o.toString())
    }

    private fun loadPresets(ctx: Context): Map<String, NanoVoiceData> {
        presets?.let { return it }
        synchronized(this) {
            presets?.let { return it }
            val text = ctx.assets.open("voices_v3_nano.json").use { it.bufferedReader().readText() }
            val root = JSONObject(text).getJSONObject("presets")
            val map = LinkedHashMap<String, NanoVoiceData>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val o = root.getJSONObject(name)
                val desc = o.optString("description", "")
                val spkJson = o.getJSONArray("speaker_emb")
                val spk = FloatArray(spkJson.length()) { spkJson.getDouble(it).toFloat() }
                val styleRows = o.getJSONArray("style")
                val flat = FloatArray(50 * 256)
                var idx = 0
                for (r in 0 until styleRows.length()) {
                    val row = styleRows.getJSONArray(r)
                    for (c in 0 until row.length()) {
                        if (idx < flat.size) flat[idx++] = row.getDouble(c).toFloat()
                    }
                }
                map[name] = NanoVoiceData(name, desc, false, spk, flat)
            }
            presets = map
            return map
        }
    }

    fun listVoices(ctx: Context): List<NanoVoiceSummary> {
        val out = mutableListOf<NanoVoiceSummary>()
        loadClonedVoice(ctx)?.let { out += NanoVoiceSummary(CLONED_ID, it.name, "Giọng clone của bạn", true) }
        loadPresets(ctx).forEach { (k, v) -> out += NanoVoiceSummary(k, v.name, v.description, false) }
        return out
    }

    private fun resolveVoice(ctx: Context, id: String): NanoVoiceData {
        if (id == CLONED_ID) loadClonedVoice(ctx)?.let { return it }
        val p = loadPresets(ctx)
        return p[id] ?: p["Minh Quân"] ?: p.values.first()
    }

    private fun readNpyFloat32(raw: ByteArray): FloatArray {
        val major = raw[6].toInt() and 0xFF
        val hlen = if (major == 1) ByteBuffer.wrap(raw, 8, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
        else ByteBuffer.wrap(raw, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val dataOff = (if (major == 1) 10 else 12) + hlen
        val count = (raw.size - dataOff) / 4
        val fb = ByteBuffer.wrap(raw, dataOff, count * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(count).also { fb.get(it) }
    }

    private fun sessionOpts(): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        setInterOpNumThreads(1)
        val cores = Runtime.getRuntime().availableProcessors()
        setIntraOpNumThreads(min(6, max(4, cores - 2)))
        addConfigEntry("session.intra_op.allow_spinning", "1")
    }

    private fun ensureLoaded(ctx: Context) {
        if (sVe != null) return
        synchronized(lock) {
            if (sVe != null) return
            if (!NanoModels.hasSynth(ctx)) throw IOException("Chưa tải gói model VieNeu Offline (~270 MB)")
            ViG2p.ensureLoaded(ctx)
            val cfg = JSONObject(NanoModels.file(ctx, "config.json").readText())
            bos = cfg.getInt("bos_id")
            eos = cfg.getInt("eos_id")
            pad = cfg.getInt("pad_id")
            fps = cfg.optDouble("flow_fps", 15.625).toFloat()
            group = cfg.optInt("group", 6)
            refMaxFrames = cfg.optInt("ref_max_frames", 140)
            val vmap = HashMap<Char, Int>()
            val vocabObj = cfg.getJSONObject("vocab")
            val vKeys = vocabObj.keys()
            while (vKeys.hasNext()) {
                val k = vKeys.next()
                if (k.length == 1) vmap[k[0]] = vocabObj.getInt(k)
            }
            vocab = vmap

            ZipFile(NanoModels.file(ctx, "constants.npz")).use { z ->
                fun arr(n: String) = readNpyFloat32(z.getInputStream(z.getEntry(n)).readBytes())
                nullSpk = arr("null_spk.npy")
                nullStyle = arr("null_style.npy")
                latMean = arr("latent_mean.npy")
                latStd = arr("latent_std.npy")
                latScale = arr("latent_scale.npy")[0]
            }

            val e = OrtEnvironment.getEnvironment().also { env = it }
            val opts = sessionOpts()
            sText = e.createSession(NanoModels.file(ctx, "text_encoder.onnx").absolutePath, opts)
            sDur = e.createSession(NanoModels.file(ctx, "duration_predictor.onnx").absolutePath, opts)
            sVe = e.createSession(NanoModels.file(ctx, "vector_estimator.onnx").absolutePath, opts)
            sDec = e.createSession(NanoModels.file(ctx, "codec_decoder.onnx").absolutePath, opts)

            val nIds = longArrayOf(bos.toLong(), eos.toLong())
            OnnxTensor.createTensor(e, LongBuffer.wrap(nIds), longArrayOf(1, 2)).use { tIds ->
                OnnxTensor.createTensor(e, FloatBuffer.wrap(nullStyle), longArrayOf(1, 50, 256)).use { tSt ->
                    sText!!.run(mapOf("ids" to tIds, "style" to tSt)).use { r ->
                        nullCtx = tensorFloats(r[0])
                        nullCtxLen = 2
                    }
                }
            }
        }
    }

    fun close() {
        synchronized(lock) {
            runCatching { sText?.close() }; sText = null
            runCatching { sDur?.close() }; sDur = null
            runCatching { sVe?.close() }; sVe = null
            runCatching { sDec?.close() }; sDec = null
        }
    }

    private fun encodePhones(phones: String): LongArray {
        val ids = ArrayList<Long>(phones.length + 2)
        ids.add(bos.toLong())
        for (ch in phones) vocab[ch]?.let { ids.add(it.toLong()) }
        ids.add(eos.toLong())
        return LongArray(ids.size) { ids[it] }
    }

    suspend fun synthToWav(
        ctx: Context,
        text: String,
        voiceId: String,
        speed: Float,
        steps: Int = 10,
        outFile: File,
    ): File = withContext(Dispatchers.Default) {
        ensureLoaded(ctx)
        val voice = resolveVoice(ctx, voiceId)
        val phones = ViG2p.phonemize(ctx, text)
        if (phones.isBlank()) throw IOException("Không có nội dung để đọc")
        val wav = inferChunk(
            phones = phones,
            spk = voice.speakerEmb,
            style = voice.style,
            steps = steps.coerceIn(6, 20),
            cfg = 3.0f,
            sway = if (steps <= 12) -1.0f else 0.0f,
            speed = speed,
        )
        AudioDsp.writeWav(outFile, wav, SAMPLE_RATE)
    }

    private fun inferChunk(
        phones: String,
        spk: FloatArray,
        style: FloatArray,
        steps: Int,
        cfg: Float,
        sway: Float,
        speed: Float,
    ): FloatArray = synchronized(lock) {
        val e = env!!
        val ids = encodePhones(phones)
        val L = ids.size
        val maskBool = arrayOf(BooleanArray(L) { ids[it] != pad.toLong() })
        val nullMaskBool = arrayOf(BooleanArray(nullCtxLen) { true })

        OnnxTensor.createTensor(e, LongBuffer.wrap(ids), longArrayOf(1, L.toLong())).use { tIds ->
            OnnxTensor.createTensor(e, FloatBuffer.wrap(style), longArrayOf(1, 50, 256)).use { tStyle ->
                OnnxTensor.createTensor(e, FloatBuffer.wrap(spk), longArrayOf(1, 192)).use { tSpk ->
                    OnnxTensor.createTensor(e, maskBool).use { tMask ->
                        val ctxArr = sText!!.run(mapOf("ids" to tIds, "style" to tStyle)).use { tensorFloats(it[0]) }
                        OnnxTensor.createTensor(e, FloatBuffer.wrap(ctxArr), longArrayOf(1, L.toLong(), 256)).use { tCtx ->
                            val logS = sDur!!.run(mapOf("ctx" to tCtx, "ctx_mask" to tMask, "spk" to tSpk)).use {
                                tensorFloats(it[0])[0]
                            }
                            val secs = min(exp(logS.toDouble()) / max(speed.toDouble(), 0.2), 15.0)
                            val T = max(2, (secs * fps).roundToInt())

                            val xSize = 144 * T
                            val rng = Random()
                            val x = FloatArray(xSize) { rng.nextGaussian().toFloat() }

                            val tg = DoubleArray(steps + 1) { i ->
                                val u = i.toDouble() / steps
                                u + sway * (cos(PI / 2.0 * u) - 1.0 + u)
                            }

                            OnnxTensor.createTensor(e, FloatBuffer.wrap(nullCtx), longArrayOf(1, nullCtxLen.toLong(), 256)).use { tNullCtx ->
                                OnnxTensor.createTensor(e, nullMaskBool).use { tNullMask ->
                                    OnnxTensor.createTensor(e, FloatBuffer.wrap(nullSpk), longArrayOf(1, 192)).use { tNullSpk ->
                                        OnnxTensor.createTensor(e, FloatBuffer.wrap(nullStyle), longArrayOf(1, 50, 256)).use { tNullStyle ->
                                            val tBuf = FloatArray(1)
                                            for (step in 0 until steps) {
                                                tBuf[0] = tg[step].toFloat()
                                                val dt = (tg[step + 1] - tg[step]).toFloat()
                                                OnnxTensor.createTensor(e, FloatBuffer.wrap(x), longArrayOf(1, 144, T.toLong())).use { tX ->
                                                    OnnxTensor.createTensor(e, FloatBuffer.wrap(tBuf), longArrayOf(1)).use { tT ->
                                                        val vCond = sVe!!.run(mapOf(
                                                            "x" to tX, "t" to tT, "ctx" to tCtx, "ctx_mask" to tMask, "spk" to tSpk, "style" to tStyle
                                                        )).use { tensorFloats(it[0]) }
                                                        if (cfg > 0f) {
                                                            val vUncond = sVe!!.run(mapOf(
                                                                "x" to tX, "t" to tT, "ctx" to tNullCtx, "ctx_mask" to tNullMask, "spk" to tNullSpk, "style" to tNullStyle
                                                            )).use { tensorFloats(it[0]) }
                                                            for (k in 0 until xSize) {
                                                                val v = vUncond[k] + cfg * (vCond[k] - vUncond[k])
                                                                x[k] += dt * v
                                                            }
                                                        } else {
                                                            for (k in 0 until xSize) x[k] += dt * vCond[k]
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            val rawWav = OnnxTensor.createTensor(e, FloatBuffer.wrap(x), longArrayOf(1, 144, T.toLong())).use { tX ->
                                sDec!!.run(mapOf("x" to tX)).use { tensorFloats(it[0]) }
                            }
                            for (i in rawWav.indices) rawWav[i] = rawWav[i].coerceIn(-1f, 1f)
                            AudioDsp.trimAndFade(rawWav, SAMPLE_RATE)
                        }
                    }
                }
            }
        }
    }

    suspend fun cloneFromUri(ctx: Context, uri: Uri, onStage: (String) -> Unit): NanoVoiceSummary = withContext(Dispatchers.Default) {
        if (!NanoModels.hasSynth(ctx)) throw IOException("Hãy tải gói model đọc VieNeu trước")
        if (!NanoModels.hasClone(ctx)) throw IOException("Chưa tải gói model clone (+92 MB)")
        ensureLoaded(ctx)

        suspend fun stage(s: String) = withContext(Dispatchers.Main) { onStage(s) }
        stage("Đang giải mã file âm thanh…")
        val (mono, sr) = decodeAudioMono(ctx, uri, maxSeconds = 20)

        stage("Đang trích xuất đặc trưng giọng nói (1/2)…")
        val wav16 = AudioDsp.resample(mono, sr, 16000)
        val (fbank, nFrames) = AudioDsp.kaldiFbank80(wav16)

        val e = env!!
        val opts = sessionOpts()
        val spkEmb: FloatArray = e.createSession(NanoModels.file(ctx, "speaker_encoder.onnx").absolutePath, opts).use { sess ->
            val inName = sess.inputNames.first()
            OnnxTensor.createTensor(e, FloatBuffer.wrap(fbank), longArrayOf(1, nFrames.toLong(), 80)).use { tIn ->
                sess.run(mapOf(inName to tIn)).use { tensorFloats(it[0]) }
            }
        }

        stage("Đang học phong cách giọng nói (2/2)…")
        val wav24Full = AudioDsp.resample(mono, sr, SAMPLE_RATE)
        val wav24 = wav24Full.copyOfRange(0, min(wav24Full.size, SAMPLE_RATE * 5))
        val (mu, fLen) = e.createSession(NanoModels.file(ctx, "codec_encoder.onnx").absolutePath, opts).use { sess ->
            val inName = sess.inputNames.first()
            OnnxTensor.createTensor(e, FloatBuffer.wrap(wav24), longArrayOf(1, 1, wav24.size.toLong())).use { tIn ->
                sess.run(mapOf(inName to tIn)).use { res ->
                    @Suppress("UNCHECKED_CAST")
                    val arr = res[0].value as Array<Array<FloatArray>>
                    val c = arr[0].size
                    val t = arr[0][0].size
                    val flat = FloatArray(c * t)
                    for (ci in 0 until c) System.arraycopy(arr[0][ci], 0, flat, ci * t, t)
                    flat to t
                }
            }
        }

        val cDim = 24
        val g = group
        val tPad = ((fLen + g - 1) / g) * g
        val tgFull = tPad / g
        val tg = min(tgFull, min((5.0f * fps).toInt(), refMaxFrames))
        val grouped = FloatArray(cDim * g * tg)
        for (c in 0 until cDim) {
            val m = latMean[c]; val s = latStd[c]
            for (frame in 0 until tg) {
                for (k in 0 until g) {
                    val srcT = frame * g + k
                    val norm = if (srcT < fLen) ((mu[c * fLen + srcT] - m) / s) * latScale else 0f
                    grouped[(c * g + k) * tg + frame] = norm
                }
            }
        }

        val refMask = arrayOf(BooleanArray(tg) { true })
        val styleArr: FloatArray = e.createSession(NanoModels.file(ctx, "reference_encoder.onnx").absolutePath, opts).use { sess ->
            OnnxTensor.createTensor(e, FloatBuffer.wrap(grouped), longArrayOf(1, (cDim * g).toLong(), tg.toLong())).use { tRef ->
                OnnxTensor.createTensor(e, refMask).use { tMask ->
                    sess.run(mapOf("ref" to tRef, "ref_mask" to tMask)).use { tensorFloats(it[0]) }
                }
            }
        }

        val saved = NanoVoiceData(
            name = "🧬 Giọng clone của tôi",
            description = "Clone từ âm thanh trên máy",
            cloned = true,
            speakerEmb = spkEmb,
            style = styleArr,
        )
        saveClonedVoice(ctx, saved)
        NanoVoiceSummary(CLONED_ID, saved.name, saved.description, true)
    }

    private fun decodeAudioMono(ctx: Context, uri: Uri, maxSeconds: Int): Pair<FloatArray, Int> {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ?: throw IOException("File không có âm thanh")
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        val pcm = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        val maxBytes = (maxSeconds + 5) * 48000 * 2 * 2
        var inDone = false; var outDone = false
        while (!outDone && pcm.size() < maxBytes) {
            if (!inDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                    else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> codec.outputFormat.let {
                    rate = it.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ch = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                o >= 0 -> {
                    val b = codec.getOutputBuffer(o)!!
                    val arr = ByteArray(info.size); b.position(info.offset); b.get(arr)
                    pcm.write(arr)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                }
            }
        }
        codec.stop(); codec.release(); ex.release()

        val sb = ByteBuffer.wrap(pcm.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = sb.remaining() / ch
        if (frames < rate * 2) throw IOException("Đoạn âm thanh quá ngắn (cần ít nhất 3 giây)")
        val mono = FloatArray(frames) { f -> var s = 0f; for (c in 0 until ch) s += sb.get(f * ch + c); s / ch / 32768f }

        val win = max(1, rate / 20)
        val nWin = frames / win
        val rms = FloatArray(nWin) { w -> var a = 0.0; for (k in 0 until win) { val v = mono[w * win + k]; a += v * v }; sqrt(a / win).toFloat() }
        val loud = rms.maxOrNull() ?: 0f
        val startWin = rms.indexOfFirst { it > loud * 0.1f }.coerceAtLeast(0)
        val start = max(0, startWin * win - rate / 10)
        val len = min(frames - start, maxSeconds * rate)
        val out = FloatArray(len) { mono[start + it] }
        val peak = out.maxOfOrNull { abs(it) }?.takeIf { it > 1e-5f } ?: 1f
        val gain = 0.89f / peak
        for (i in out.indices) out[i] *= gain
        return out to rate
    }

    private fun tensorFloats(v: ai.onnxruntime.OnnxValue): FloatArray {
        if (v is OnnxTensor) {
            val fb = v.floatBuffer
            val out = FloatArray(fb.remaining())
            fb.get(out)
            return out
        }
        val out = ArrayList<Float>()
        fun walk(x: Any?) {
            when (x) {
                is FloatArray -> for (f in x) out.add(f)
                is Array<*> -> for (e in x) walk(e)
            }
        }
        walk(v.value)
        return FloatArray(out.size) { out[it] }
    }
}
