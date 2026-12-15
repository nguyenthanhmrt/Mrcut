package com.mrcut.editor.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class ModelDownloadProgress(
    val active: Boolean = false,
    val label: String = "",
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0) (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/**
 * Manages on-demand download of VieNeu-TTS v3 Nano ONNX graphs from Hugging Face (ported from BongAI).
 */
object NanoModels {
    private const val REPO = "https://huggingface.co/pnnbao-ump/VieNeu-TTS-v3-Nano/resolve/main/"

    val SYNTH_FILES = listOf(
        "config.json" to 3_000L,
        "constants.npz" to 55_000L,
        "duration_predictor.onnx" to 730_000L,
        "text_encoder.onnx" to 27_500_000L,
        "codec_decoder.onnx" to 100_000_000L,
        "vector_estimator.onnx" to 155_500_000L,
    )

    val CLONE_FILES = listOf(
        "reference_encoder.onnx" to 11_300_000L,
        "speaker_encoder.onnx" to 28_300_000L,
        "codec_encoder.onnx" to 56_800_000L,
    )

    val progress = MutableStateFlow(ModelDownloadProgress())

    fun dir(ctx: Context): File = File(ctx.filesDir, "vieneu_nano").apply { mkdirs() }
    fun file(ctx: Context, name: String): File = File(dir(ctx), name)

    fun hasSynth(ctx: Context): Boolean = SYNTH_FILES.all { (n, _) -> file(ctx, n).let { it.exists() && it.length() > 100 } }
    fun hasClone(ctx: Context): Boolean = CLONE_FILES.all { (n, _) -> file(ctx, n).let { it.exists() && it.length() > 100 } }

    fun diskMb(ctx: Context): Int = ((dir(ctx).listFiles()?.sumOf { it.length() } ?: 0L) / (1024 * 1024)).toInt()

    fun clearAll(ctx: Context) {
        VieNeuNano.close()
        dir(ctx).listFiles()?.forEach { if (it.name != "cloned_voice.json") it.delete() }
    }

    suspend fun download(ctx: Context, files: List<Pair<String, Long>>, title: String) = withContext(Dispatchers.IO) {
        val missing = files.filter { (n, _) -> !file(ctx, n).let { it.exists() && it.length() > 100 } }
        if (missing.isEmpty()) return@withContext
        val estTotal = missing.sumOf { it.second }
        var finished = 0L
        progress.value = ModelDownloadProgress(true, title, 0, estTotal)
        try {
            for ((idx, pair) in missing.withIndex()) {
                val (name, est) = pair
                val dst = file(ctx, name)
                val part = File(dir(ctx), "$name.part")
                downloadSingleFile(REPO + name, part) { got, contentLen ->
                    val realLen = contentLen.takeIf { it > 0 } ?: est
                    progress.value = ModelDownloadProgress(
                        active = true,
                        label = "$title (${idx + 1}/${missing.size}: $name)",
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
            progress.value = ModelDownloadProgress(active = false, error = e.message ?: "Lỗi tải model")
            throw e
        }
    }

    private fun downloadSingleFile(urlStr: String, dest: File, onProgress: (Long, Long) -> Unit) {
        var currentUrl = urlStr
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mrcut/1.1 Android")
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
                throw IOException("Tải thất bại (HTTP $code)")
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
        throw IOException("Quá nhiều chuyển hướng khi tải model")
    }
}
