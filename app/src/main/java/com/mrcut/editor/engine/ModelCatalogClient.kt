package com.mrcut.editor.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class FetchedModels(
    val llmModels: List<String>,
    val asrModels: List<String>,
)

/**
 * Queries live provider /models endpoints (Gemini, Groq, OpenAI) whenever an API key is set
 * so Mrcut always discovers and selects the newest available models automatically.
 */
object ModelCatalogClient {

    suspend fun fetchGeminiModels(apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) throw IOException("Thiếu Gemini API Key")
        val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100&key=${URLEncoder.encode(key, "UTF-8")}"
        val body = httpGet(url, null)
        parseGeminiModels(body)
    }

    suspend fun fetchOpenAiCompatModels(baseUrl: String, apiKey: String): FetchedModels = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) throw IOException("Thiếu API Key")
        val body = httpGet("$baseUrl/models", "Bearer $key")
        parseOpenAiCompatModels(body)
    }

    internal fun parseGeminiModels(rawJson: String): List<String> {
        val arr = JSONObject(rawJson).optJSONArray("models") ?: return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val methods = m.optJSONArray("supportedGenerationMethods")
            var supportsGen = false
            if (methods != null) {
                for (j in 0 until methods.length()) {
                    if (methods.optString(j) == "generateContent") {
                        supportsGen = true
                        break
                    }
                }
            }
            if (!supportsGen) continue
            val id = m.optString("name", "").removePrefix("models/").trim()
            if (id.startsWith("gemini-") &&
                !id.contains("embedding") &&
                !id.contains("imagen") &&
                !id.contains("veo") &&
                !id.contains("tts")
            ) {
                list.add(id)
            }
        }
        return list.distinct().sortedWith(
            compareByDescending<String> { geminiPriority(it) }.thenByDescending { it }
        )
    }

    private fun geminiPriority(id: String): Int = when {
        id.contains("gemini-3") && id.contains("flash") -> 100
        id.contains("gemini-3") -> 95
        id.contains("gemini-2.5-flash") && !id.contains("lite") -> 90
        id.contains("gemini-2.5-pro") -> 88
        id.contains("gemini-2.5-flash-lite") -> 85
        id.contains("gemini-2.0-flash") -> 75
        else -> 50
    }

    internal fun parseOpenAiCompatModels(rawJson: String): FetchedModels {
        val arr = JSONObject(rawJson).optJSONArray("data") ?: return FetchedModels(emptyList(), emptyList())
        val llms = mutableListOf<String>()
        val asrs = mutableListOf<String>()
        val createdMap = HashMap<String, Long>()

        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val id = item.optString("id", "").trim()
            if (id.isEmpty()) continue
            val lower = id.lowercase()
            createdMap[id] = item.optLong("created", 0L)

            when {
                lower.contains("whisper") || lower.contains("transcribe") -> {
                    asrs.add(id)
                }
                lower.contains("embed") || lower.contains("tts") || lower.contains("dall-e") ||
                    lower.contains("moderation") || lower.contains("guard") || lower.contains("playai") ||
                    lower.contains("realtime") || lower.contains("image") || lower.contains("audio") ||
                    lower.contains("sora") || lower.contains("babbage") || lower.contains("davinci") -> {
                    // skip non-text translation models
                }
                else -> {
                    llms.add(id)
                }
            }
        }

        val sortedAsr = asrs.distinct().sortedWith(
            compareByDescending<String> { asrPriority(it) }
                .thenByDescending { createdMap[it] ?: 0L }
        )
        val sortedLlm = llms.distinct().sortedWith(
            compareByDescending<String> { llmPriority(it) }
                .thenByDescending { createdMap[it] ?: 0L }
        )
        return FetchedModels(llmModels = sortedLlm, asrModels = sortedAsr)
    }

    private fun asrPriority(id: String): Int {
        val l = id.lowercase()
        return when {
            l.contains("gpt-4o-transcribe") -> 100
            l.contains("gpt-4o-mini-transcribe") -> 95
            l.contains("whisper-large-v3-turbo") -> 92
            l.contains("whisper-large-v3") -> 88
            l == "whisper-1" -> 80
            else -> 50
        }
    }

    private fun llmPriority(id: String): Int {
        val l = id.lowercase()
        return when {
            l.startsWith("gpt-5") && l.contains("mini") -> 100
            l.startsWith("gpt-5") -> 98
            l.startsWith("gpt-4.1-mini") -> 95
            l.startsWith("gpt-4.1") -> 92
            l.startsWith("gpt-4o-mini") -> 88
            l.contains("llama-4") -> 96
            l.contains("llama-3.3-70b") -> 92
            l.contains("qwen") -> 85
            l.contains("deepseek") -> 84
            else -> 50
        }
    }

    private fun httpGet(urlStr: String, authHeader: String?): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 20_000
            if (authHeader != null) setRequestProperty("Authorization", authHeader)
            setRequestProperty("User-Agent", "Mrcut/1.6 Android")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("Lỗi tải danh sách model (HTTP $code)")
            return body
        } finally {
            conn.disconnect()
        }
    }
}
