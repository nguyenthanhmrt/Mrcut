package com.mrcut.editor.voice

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.Normalizer

/**
 * Vietnamese + bilingual text normalizer and G2P ported from BongAI
 * backed by `assets/vi_g2p.tsv`.
 */
object ViG2p {
    private val viDict = HashMap<String, String>(24000)
    private val enDict = HashMap<String, String>(11000)
    private val commonDict = HashMap<String, Pair<String, String>>(300)
    @Volatile private var loaded = false

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            ctx.assets.open("vi_g2p.tsv").use { raw ->
                BufferedReader(InputStreamReader(raw, Charsets.UTF_8)).useLines { seq ->
                    seq.forEach { line ->
                        val p = line.split('\t')
                        if (p.size < 3) return@forEach
                        when (p[0]) {
                            "V" -> viDict[p[1]] = p[2]
                            "E" -> enDict[p[1]] = p[2]
                            "C" -> if (p.size >= 4) commonDict[p[1]] = p[2] to p[3]
                        }
                    }
                }
            }
            loaded = true
        }
    }

    private val emotionMap = mapOf(
        "cười" to "①", "cuoi" to "①", "chuckle" to "①",
        "thở dài" to "②", "tho dai" to "②", "sigh" to "②",
        "hắng giọng" to "③", "hang giong" to "③", "clear throat" to "③",
    )
    private val emotionRe = Regex("\\[([^\\]]+)]")
    private val viAccents = Regex("[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]")

    private val digits = arrayOf("không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín")

    private fun readThree(n: Int, full: Boolean): String {
        val h = n / 100
        val t = (n % 100) / 10
        val u = n % 10
        val sb = StringBuilder()
        if (h > 0 || full) {
            sb.append(digits[h]).append(" trăm")
            if (t == 0 && u > 0) sb.append(" linh")
        }
        when {
            t > 1 -> {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(digits[t]).append(" mươi")
                if (u == 1) sb.append(" mốt")
                else if (u == 4) sb.append(" tư")
                else if (u == 5) sb.append(" lăm")
                else if (u > 0) sb.append(' ').append(digits[u])
            }
            t == 1 -> {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append("mười")
                if (u == 5) sb.append(" lăm")
                else if (u > 0) sb.append(' ').append(digits[u])
            }
            u > 0 -> {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(digits[u])
            }
        }
        return sb.toString()
    }

    fun numberToVi(num: Long): String {
        if (num == 0L) return "không"
        if (num < 0L) return "âm " + numberToVi(-num)
        if (num >= 1_000_000_000_000L) return num.toString().map { digits[it - '0'] }.joinToString(" ")
        val units = arrayOf("", "nghìn", "triệu", "tỷ")
        val groups = mutableListOf<Int>()
        var x = num
        while (x > 0) { groups += (x % 1000).toInt(); x /= 1000 }
        val parts = mutableListOf<String>()
        for (i in groups.indices.reversed()) {
            val g = groups[i]
            if (g == 0) continue
            val full = i < groups.lastIndex
            val s = readThree(g, full)
            parts += if (units[i].isNotEmpty()) "$s ${units[i]}" else s
        }
        return parts.joinToString(" ")
    }

    fun normalize(raw: String): String {
        var t = Normalizer.normalize(raw, Normalizer.Form.NFC)
        t = emotionRe.replace(t) { m -> emotionMap[m.groupValues[1].trim().lowercase()]?.let { " $it " } ?: " " }
        t = Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4})\\b").replace(t) { m ->
            val d = m.groupValues[1].toLongOrNull() ?: return@replace m.value
            val mo = m.groupValues[2].toLongOrNull() ?: return@replace m.value
            val y = m.groupValues[3].toLongOrNull() ?: return@replace m.value
            "ngày ${numberToVi(d)} tháng ${numberToVi(mo)} năm ${numberToVi(y)}"
        }
        t = Regex("\\b(\\d{1,2}):(\\d{2})\\b").replace(t) { m ->
            val h = m.groupValues[1].toLongOrNull() ?: return@replace m.value
            val mi = m.groupValues[2].toLongOrNull() ?: return@replace m.value
            if (mi == 0L) "${numberToVi(h)} giờ" else "${numberToVi(h)} giờ ${numberToVi(mi)} phút"
        }
        t = Regex("(\\d+(?:[.,]\\d+)?)\\s*%").replace(t) { m -> "${readDecimal(m.groupValues[1])} phần trăm" }
        t = Regex("\\$\\s*(\\d+(?:[.,]\\d+)?)").replace(t) { m -> "${readDecimal(m.groupValues[1])} đô la" }
        t = Regex("\\b(\\d+)[.,](\\d+)\\b").replace(t) { m ->
            val a = m.groupValues[1]
            val b = m.groupValues[2]
            if (b.length == 3 && m.value.contains('.')) numberToVi((a + b).toLongOrNull() ?: 0)
            else "${numberToVi(a.toLongOrNull() ?: 0)} phẩy ${b.map { digits[it - '0'] }.joinToString(" ")}"
        }
        t = Regex("\\b\\d+\\b").replace(t) { m ->
            val s = m.value
            if (s.length > 1 && s.startsWith('0')) s.map { digits[it - '0'] }.joinToString(" ")
            else numberToVi(s.toLongOrNull() ?: 0)
        }
        t = t.replace("&", " và ").replace("+", " cộng ").replace("=", " bằng ")
            .replace(";", ",").replace(":", ",").replace("…", ".")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun readDecimal(s: String): String {
        val parts = s.split('.', ',')
        return if (parts.size == 2) "${numberToVi(parts[0].toLongOrNull() ?: 0)} phẩy ${parts[1].map { digits[it - '0'] }.joinToString(" ")}"
        else numberToVi(s.toLongOrNull() ?: 0)
    }

    private fun puncNorm(s: String): String {
        val t = s.trim()
        if (t.isEmpty()) return t
        val words = t.split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }
        val last = t.last()
        return when {
            words < 5 -> t.trimEnd(',', '.', '!', '?') + "."
            last in ",.!?" -> t
            else -> "$t."
        }
    }

    private val tokenRe = Regex("([①②③])|([\\p{L}]+(?:['’][\\p{L}]+)*)|([,.!?])")

    fun phonemize(ctx: Context, text: String): String {
        ensureLoaded(ctx)
        val norm = puncNorm(normalize(text))
        if (norm.isEmpty()) return ""
        val tokens = tokenRe.findAll(norm).toList()
        val hasVi = tokens.any { m ->
            val w = m.groupValues[2].lowercase()
            w.isNotEmpty() && (viAccents.containsMatchIn(w) || (w in viDict && w !in enDict))
        }
        val sb = StringBuilder()
        for (m in tokens) {
            val emo = m.groupValues[1]
            val word = m.groupValues[2]
            val punct = m.groupValues[3]
            when {
                emo.isNotEmpty() -> {
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(emo)
                }
                punct.isNotEmpty() -> {
                    if (sb.isNotEmpty() && sb.last() !in ",.!?") sb.append(punct)
                }
                word.isNotEmpty() -> {
                    val ph = lookupWord(word.lowercase(), preferVi = hasVi)
                    if (ph.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append(ph)
                    }
                }
            }
        }
        return sb.toString().trim()
    }

    private fun lookupWord(w: String, preferVi: Boolean): String {
        commonDict[w]?.let { (v, e) -> return if (preferVi && v.isNotEmpty()) v else e.ifEmpty { v } }
        viDict[w]?.let { return it }
        enDict[w]?.let { return it }
        if (w.length >= 4) {
            for (k in w.length - 2 downTo 2) {
                val a = w.substring(0, k); val b = w.substring(k)
                val pa = viDict[a] ?: enDict[a]
                val pb = viDict[b] ?: enDict[b]
                if (pa != null && pb != null) return "$pa $pb"
            }
        }
        return w.mapNotNull { ch -> viDict[ch.toString()] ?: enDict[ch.toString()] }.joinToString(" ")
    }
}
