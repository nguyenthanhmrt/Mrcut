package com.mrcut.editor.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class TranslateLang(val code: String, val label: String, val ttsLocale: String) {
    AUTO("auto", "Tự động", "vi-VN"),
    VI("vi", "Tiếng Việt", "vi-VN"),
    EN("en", "Tiếng Anh", "en-US"),
    ZH("zh-CN", "Tiếng Trung", "zh-CN"),
    JA("ja", "Tiếng Nhật", "ja-JP"),
    KO("ko", "Tiếng Hàn", "ko-KR"),
    TH("th", "Tiếng Thái", "th-TH"),
    FR("fr", "Tiếng Pháp", "fr-FR"),
}

enum class TranslateEngineMode(val label: String) {
    GOOGLE_GTX("Google GTX (Miễn phí)"),
    GEMINI("Gemini 2.5 Flash (AI)"),
    GROQ_LLM("Groq Llama-3.3 (AI)"),
    OPENAI_LLM("OpenAI GPT-4o-mini"),
}

enum class TranslateTone(val label: String, val promptHint: String) {
    VLOG("Vlog / TikTok", "Tự nhiên, đời thường, ngắn gọn, bắt nhịp video ngắn TikTok/YouTube."),
    MOVIE("Phim / Truyện", "Giàu cảm xúc, giữ nhất quán đại từ xưng hô (anh/em, tôi/cậu, ta/ngươi) theo ngữ cảnh hội thoại."),
    TECH("Công nghệ", "Mạch lạc, chính xác, giữ nguyên thuật ngữ tiếng Anh chuyên ngành phổ biến."),
    FORMAL("Tin tức", "Trang trọng, chuẩn mực, rõ ràng như bản tin truyền hình."),
}

/**
 * Dual-mode subtitle & script translator:
 * - Free zero-key Google GTX fallback
 * - Context-aware LLM translation (Gemini 2.5 Flash / Groq Llama-3.3-70B / OpenAI GPT-4o-mini)
 *   with 4 Tone Presets, Glossary enforcement, and duration-aware conciseness.
 */
object TranslatorEngine {

    suspend fun translateText(
        text: String,
        sourceLang: TranslateLang = TranslateLang.AUTO,
        targetLang: TranslateLang = TranslateLang.VI,
    ): String = withContext(Dispatchers.IO) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext ""
        if (sourceLang != TranslateLang.AUTO && sourceLang.code == targetLang.code) {
            return@withContext trimmed
        }
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val urlStr = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=${sourceLang.code}&tl=${targetLang.code}&dt=t&q=$encoded"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 15_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("Lỗi dịch thuật (HTTP $code)")
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseGtxResponse(body)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun translateLines(
        lines: List<String>,
        sourceLang: TranslateLang,
        targetLang: TranslateLang,
        engine: TranslateEngineMode = TranslateEngineMode.GOOGLE_GTX,
        apiKey: String = "",
        tone: TranslateTone = TranslateTone.VLOG,
        glossaryRaw: String = "",
        durationsMs: List<Long>? = null,
        modelOverride: String? = null,
    ): List<String> = withContext(Dispatchers.IO) {
        if (lines.isEmpty()) return@withContext emptyList()
        val glossary = parseGlossary(glossaryRaw)

        if (engine != TranslateEngineMode.GOOGLE_GTX && apiKey.isNotBlank()) {
            val aiResult = runCatching {
                translateWithLlmBatched(lines, targetLang, engine, apiKey.trim(), tone, glossary, durationsMs, modelOverride)
            }.getOrNull()
            if (aiResult != null && aiResult.size == lines.size) {
                return@withContext aiResult.map { applyGlossaryPost(it, glossary) }
            }
        }

        // Fallback: Google GTX batch
        val sep = "\n§§§\n"
        val joined = lines.joinToString(sep)
        val translated = translateText(joined, sourceLang, targetLang)
        val split = translated.split(Regex("\\s*§§§\\s*"))
        val rawOut = if (split.size == lines.size) {
            split.map { it.trim() }
        } else {
            lines.map { line -> runCatching { translateText(line, sourceLang, targetLang) }.getOrDefault(line) }
        }
        rawOut.map { applyGlossaryPost(it, glossary) }
    }

    private fun translateWithLlmBatched(
        lines: List<String>,
        targetLang: TranslateLang,
        engine: TranslateEngineMode,
        apiKey: String,
        tone: TranslateTone,
        glossary: List<Pair<String, String>>,
        durationsMs: List<Long>?,
        modelOverride: String?,
    ): List<String> {
        val batchSize = 35
        val out = MutableList(lines.size) { lines[it] }
        var start = 0
        while (start < lines.size) {
            val end = minOf(lines.size, start + batchSize)
            val slice = lines.subList(start, end)
            val durSlice = durationsMs?.subList(start, end)
            val batchTranslated = callLlmSingleBatch(slice, targetLang, engine, apiKey, tone, glossary, durSlice, modelOverride)
            for (i in slice.indices) {
                out[start + i] = batchTranslated.getOrElse(i) { slice[i] }
            }
            start = end
        }
        return out
    }

    private fun callLlmSingleBatch(
        lines: List<String>,
        targetLang: TranslateLang,
        engine: TranslateEngineMode,
        apiKey: String,
        tone: TranslateTone,
        glossary: List<Pair<String, String>>,
        durationsMs: List<Long>?,
        modelOverride: String?,
    ): List<String> {
        val itemsJson = JSONArray()
        lines.forEachIndexed { idx, line ->
            itemsJson.put(JSONObject().apply {
                put("i", idx)
                put("t", line)
                durationsMs?.getOrNull(idx)?.let { put("ms", it) }
            })
        }

        val glossaryNote = if (glossary.isNotEmpty()) {
            "\nTừ điển bắt buộc giữ đúng cách dịch: " + glossary.joinToString("; ") { "${it.first} -> ${it.second}" }
        } else {
            ""
        }

        val systemPrompt = """
            Bạn là biên dịch viên phụ đề video chuyên nghiệp.
            Hãy dịch toàn bộ danh sách câu phụ đề sang ${targetLang.label} theo đúng ngữ cảnh cả đoạn hội thoại.
            Phong cách: ${tone.promptHint}$glossaryNote
            Quy tắc quan trọng:
            1. Giữ nguyên số lượng phần tử và đúng chỉ số "i".
            2. Nếu câu có thời lượng "ms" ngắn (< 2000ms), hãy dịch cô đọng tự nhiên để người xem kịp đọc và lồng tiếng không bị gấp.
            3. CHỈ trả về JSON hợp lệ dạng: {"items":[{"i":0,"t":"bản dịch"},...]} — không giải thích thêm.
        """.trimIndent()

        val userPrompt = itemsJson.toString()

        val chosenModel = modelOverride?.trim()?.takeIf { it.isNotEmpty() }
        val rawResponse = when (engine) {
            TranslateEngineMode.GEMINI -> callGemini(apiKey, chosenModel ?: "gemini-2.5-flash", systemPrompt, userPrompt)
            TranslateEngineMode.GROQ_LLM -> callOpenAiCompat(
                endpoint = "https://api.groq.com/openai/v1/chat/completions",
                apiKey = apiKey,
                model = chosenModel ?: "llama-3.3-70b-versatile",
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
            )
            TranslateEngineMode.OPENAI_LLM -> callOpenAiCompat(
                endpoint = "https://api.openai.com/v1/chat/completions",
                apiKey = apiKey,
                model = chosenModel ?: "gpt-4o-mini",
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
            )
            TranslateEngineMode.GOOGLE_GTX -> throw IllegalStateException()
        }

        return parseLlmJsonList(rawResponse, lines)
    }

    private fun callGemini(apiKey: String, model: String, systemPrompt: String, userPrompt: String): String {
        val safeModel = model.removePrefix("models/")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(safeModel, "UTF-8")}:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}"
        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.25)
                put("responseMimeType", "application/json")
            })
        }
        val body = postJson(url, payload.toString(), null)
        val root = JSONObject(body)
        return root.getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
    }

    private fun callOpenAiCompat(
        endpoint: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
    ): String {
        val payload = JSONObject().apply {
            put("model", model)
            put("temperature", 0.25)
            put("response_format", JSONObject().put("type", "json_object"))
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            })
        }
        val body = postJson(endpoint, payload.toString(), "Bearer $apiKey")
        val root = JSONObject(body)
        return root.getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
    }

    private fun postJson(urlStr: String, jsonBody: String, authHeader: String?): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            if (authHeader != null) setRequestProperty("Authorization", authHeader)
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("Lỗi dịch AI ($code): ${text.take(140)}")
            return text
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseLlmJsonList(raw: String, fallback: List<String>): List<String> {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val obj = JSONObject(cleaned)
        val arr = obj.getJSONArray("items")
        val result = fallback.toMutableList()
        for (k in 0 until arr.length()) {
            val item = arr.getJSONObject(k)
            val idx = item.optInt("i", k)
            val text = item.optString("t", "").trim()
            if (idx in result.indices && text.isNotEmpty()) {
                result[idx] = text
            }
        }
        return result
    }

    internal fun parseGlossary(raw: String): List<Pair<String, String>> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',', '\n', ';')
            .mapNotNull { entry ->
                val parts = entry.split('=', ':')
                if (parts.size >= 2) {
                    val k = parts[0].trim()
                    val v = parts[1].trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) k to v else null
                } else null
            }
    }

    private fun applyGlossaryPost(text: String, glossary: List<Pair<String, String>>): String {
        var out = text
        for ((src, dst) in glossary) {
            out = out.replace(src, dst, ignoreCase = true)
        }
        return out
    }

    /**
     * Generates 3 viral TikTok/YouTube titles + 10 relevant hashtags from the project's subtitles.
     */
    suspend fun generateSocialCopy(
        subtitles: List<String>,
        engine: TranslateEngineMode,
        apiKey: String,
        modelOverride: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val transcript = subtitles.joinToString(" ").take(2500).trim()
        if (transcript.isEmpty()) throw IOException("Video chưa có phụ đề để AI gợi ý tiêu đề.")
        if (engine == TranslateEngineMode.GOOGLE_GTX || apiKey.isBlank()) {
            // Instant offline smart fallback when no AI key is provided
            val lead = subtitles.firstOrNull()?.replace('\n', ' ')?.take(58)?.trim().orEmpty()
            return@withContext """
                🔥 Tiêu đề gợi ý:
                1. $lead...
                2. Bí kíp cực hay bạn không nên bỏ qua!
                3. Xem hết video này để hiểu rõ chi tiết 👇

                #️⃣ Hashtag:
                #Mrcut #VideoEdit #TikTokVN #Reels #Shorts #Trending #Viral #Review #ChiaSe #CapCutStyle
            """.trimIndent()
        }

        val sysPrompt = """
            Bạn là chuyên gia sáng tạo nội dung TikTok / YouTube Shorts tại Việt Nam.
            Dựa vào lời thoại video dưới đây, hãy viết bằng tiếng Việt:
            - 3 tiêu đề ngắn gọn, thu hút người xem (đánh số 1, 2, 3)
            - 10 hashtag phù hợp nhất trên 1 dòng.
            Trả về văn bản gọn đẹp, không dài dòng.
        """.trimIndent()
        val chosen = modelOverride?.trim()?.takeIf { it.isNotEmpty() }
        when (engine) {
            TranslateEngineMode.GEMINI -> {
                val safeModel = (chosen ?: "gemini-2.5-flash").removePrefix("models/")
                val url = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(safeModel, "UTF-8")}:generateContent?key=${URLEncoder.encode(apiKey.trim(), "UTF-8")}"
                val payload = JSONObject().apply {
                    put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                    put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", transcript)))))
                }
                val body = postJson(url, payload.toString(), null)
                JSONObject(body).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").trim()
            }
            TranslateEngineMode.GROQ_LLM -> {
                val payload = JSONObject().apply {
                    put("model", chosen ?: "llama-3.3-70b-versatile")
                    put("messages", JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", sysPrompt))
                        put(JSONObject().put("role", "user").put("content", transcript))
                    })
                }
                val body = postJson("https://api.groq.com/openai/v1/chat/completions", payload.toString(), "Bearer ${apiKey.trim()}")
                JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
            }
            TranslateEngineMode.OPENAI_LLM -> {
                val payload = JSONObject().apply {
                    put("model", chosen ?: "gpt-4o-mini")
                    put("messages", JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", sysPrompt))
                        put(JSONObject().put("role", "user").put("content", transcript))
                    })
                }
                val body = postJson("https://api.openai.com/openai/v1/chat/completions", payload.toString(), "Bearer ${apiKey.trim()}")
                JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
            }
            TranslateEngineMode.GOOGLE_GTX -> ""
        }
    }

    internal fun parseGtxResponse(rawJson: String): String {
        val root = JSONArray(rawJson)
        val sentences = root.optJSONArray(0) ?: return ""
        val sb = StringBuilder()
        for (i in 0 until sentences.length()) {
            val seg = sentences.optJSONArray(i) ?: continue
            val part = seg.optString(0, "")
            if (part.isNotEmpty()) sb.append(part)
        }
        return sb.toString().trim()
    }
}
