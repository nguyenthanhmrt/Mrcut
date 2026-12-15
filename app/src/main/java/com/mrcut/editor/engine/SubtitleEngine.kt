package com.mrcut.editor.engine

import com.mrcut.editor.model.TextAnimation
import com.mrcut.editor.model.TextOverlayItem
import com.mrcut.editor.model.TextStylePreset
import java.util.Locale

data class SubtitleCue(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

enum class SubtitlePreset(
    val label: String,
    val style: TextStylePreset,
    val animation: TextAnimation,
    val fontSizeSp: Float,
    val yFraction: Float,
) {
    TIKTOK_GOLD("TikTok Vàng", TextStylePreset.YELLOW_BADGE, TextAnimation.POP, 22f, 0.78f),
    CINEMA_SUB("Phim Điện ảnh", TextStylePreset.CLASSIC_OUTLINE, TextAnimation.FADE, 19f, 0.86f),
    NEWS_REVIEW("Review Tin tức", TextStylePreset.DARK_PILL, TextAnimation.SLIDE_UP, 20f, 0.82f),
    BILINGUAL_CLEAN("Song ngữ Gọn", TextStylePreset.DARK_PILL, TextAnimation.FADE, 17f, 0.85f),
    NEON_GAMING("Neon Gaming", TextStylePreset.NEON_CYAN, TextAnimation.POP, 22f, 0.80f),
}

/**
 * SRT parser + script splitter + CapCut-style subtitle overlay generator.
 */
object SubtitleEngine {

    private val srtTimeRe = Regex(
        "(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})"
    )

    fun parseSrt(raw: String): List<SubtitleCue> {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        val blocks = normalized.split(Regex("\\n\\s*\\n"))
        val result = mutableListOf<SubtitleCue>()
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue
            val timeIdx = lines.indexOfFirst { srtTimeRe.containsMatchIn(it) }
            if (timeIdx < 0 || timeIdx >= lines.lastIndex) continue
            val m = srtTimeRe.find(lines[timeIdx]) ?: continue
            val startMs = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val endMs = toMs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            val text = lines.drop(timeIdx + 1).joinToString("\n").replace(Regex("<[^>]+>"), "").trim()
            if (text.isNotEmpty() && endMs > startMs) {
                result.add(SubtitleCue(text = text, startMs = startMs, endMs = endMs))
            }
        }
        return result
    }

    /** Splits a free-form script into clean subtitle sentences (<= 70 chars each). */
    fun splitScriptIntoLines(script: String, maxCharsPerLine: Int = 75): List<String> {
        val out = mutableListOf<String>()
        val rawLines = script.replace("\r\n", "\n").split('\n')
        for (raw in rawLines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val sentences = Regex("[^.!?…]+[.!?…]*").findAll(trimmed).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
            for (sent in sentences) {
                if (sent.length <= maxCharsPerLine) {
                    out.add(sent)
                } else {
                    val words = sent.split(Regex("\\s+"))
                    val buf = StringBuilder()
                    for (w in words) {
                        if (buf.isNotEmpty() && buf.length + 1 + w.length > maxCharsPerLine) {
                            out.add(buf.toString())
                            buf.clear()
                        }
                        if (buf.isNotEmpty()) buf.append(' ')
                        buf.append(w)
                    }
                    if (buf.isNotEmpty()) out.add(buf.toString())
                }
            }
        }
        return out
    }

    /** Distributes script lines proportionally by character length across [startMs..startMs+durationMs]. */
    fun distributeLinesOnTimeline(
        lines: List<String>,
        startMs: Long,
        totalDurationMs: Long,
    ): List<SubtitleCue> {
        val clean = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return emptyList()
        val span = totalDurationMs.coerceAtLeast(clean.size * 1200L)
        val totalChars = clean.sumOf { it.length.coerceAtLeast(4) }.toDouble()
        var cursor = startMs
        return clean.mapIndexed { idx, line ->
            val weight = line.length.coerceAtLeast(4) / totalChars
            val dur = if (idx == clean.lastIndex) {
                (startMs + span - cursor).coerceAtLeast(600L)
            } else {
                (span * weight).toLong().coerceAtLeast(700L)
            }
            val cue = SubtitleCue(text = line, startMs = cursor, endMs = cursor + dur)
            cursor += dur
            cue
        }
    }

    fun cuesToTextOverlays(
        cues: List<SubtitleCue>,
        style: TextStylePreset = TextStylePreset.DARK_PILL,
        animation: TextAnimation = TextAnimation.FADE,
        fontSizeSp: Float = 20f,
        yFraction: Float = 0.84f,
    ): List<TextOverlayItem> {
        return cues.map { cue ->
            TextOverlayItem(
                text = cue.text,
                startMs = cue.startMs,
                endMs = cue.endMs,
                xFraction = 0.5f,
                yFraction = yFraction,
                fontSizeSp = fontSizeSp,
                style = style,
                animation = animation,
            )
        }
    }

    fun exportSrt(overlays: List<TextOverlayItem>): String {
        val sorted = overlays.filter { it.text.isNotBlank() }.sortedBy { it.startMs }
        return buildString {
            sorted.forEachIndexed { idx, item ->
                append(idx + 1).append('\n')
                append(formatSrtTimestamp(item.startMs))
                    .append(" --> ")
                    .append(formatSrtTimestamp(item.endMs.coerceAtLeast(item.startMs + 200L)))
                    .append('\n')
                append(item.text.trim()).append("\n\n")
            }
        }.trimEnd() + "\n"
    }

    fun formatSrtTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val mins = (safe % 3_600_000L) / 60_000L
        val secs = (safe % 60_000L) / 1000L
        val millis = safe % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, mins, secs, millis)
    }

    /**
     * Smart line-break for vertical 9:16 video: wraps long lines cleanly at word boundaries.
     */
    fun wrapSubtitleText(text: String, maxCharsPerLine: Int = 32): String {
        return text.split('\n').joinToString("\n") { paragraph ->
            val trimmed = paragraph.trim()
            if (trimmed.length <= maxCharsPerLine) return@joinToString trimmed
            val words = trimmed.split(Regex("\\s+"))
            val lines = mutableListOf<String>()
            val buf = StringBuilder()
            for (w in words) {
                if (buf.isNotEmpty() && buf.length + 1 + w.length > maxCharsPerLine) {
                    lines.add(buf.toString())
                    buf.clear()
                }
                if (buf.isNotEmpty()) buf.append(' ')
                buf.append(w)
            }
            if (buf.isNotEmpty()) lines.add(buf.toString())
            lines.joinToString("\n")
        }
    }

    /**
     * Subtitle Refiner:
     * 1. Splits overly long cues (> 68 chars or > 5.5s) into 2 smoothly timed consecutive cues.
     * 2. Eliminates overlapping timestamps & guarantees minimum readable duration (>= 800ms).
     * 3. Applies clean Smart Line-Break for vertical 9:16 viewing.
     */
    fun refineSubtitles(
        cues: List<SubtitleCue>,
        maxCharsPerLine: Int = 32,
        maxDurationMs: Long = 5500L,
        minDurationMs: Long = 800L,
    ): List<SubtitleCue> {
        if (cues.isEmpty()) return emptyList()
        val sorted = cues.filter { it.text.isNotBlank() }.sortedBy { it.startMs }
        val splitList = mutableListOf<SubtitleCue>()

        for (cue in sorted) {
            val clean = cue.text.replace(Regex("\\s+"), " ").trim()
            val dur = (cue.endMs - cue.startMs).coerceAtLeast(minDurationMs)
            val needsSplit = (clean.length > maxCharsPerLine * 2 + 4 || dur > maxDurationMs) && clean.contains(' ')
            if (needsSplit) {
                val words = clean.split(' ')
                val midChar = clean.length / 2
                var acc = 0
                var splitIdx = words.size / 2
                for (i in words.indices) {
                    acc += words[i].length + 1
                    if (acc >= midChar && i > 0) {
                        splitIdx = i
                        break
                    }
                }
                val part1 = words.take(splitIdx).joinToString(" ").trim()
                val part2 = words.drop(splitIdx).joinToString(" ").trim()
                if (part1.isNotEmpty() && part2.isNotEmpty()) {
                    val ratio = part1.length.toFloat() / (part1.length + part2.length).toFloat()
                    val midMs = cue.startMs + (dur * ratio).toLong().coerceIn(400L, dur - 400L)
                    splitList.add(SubtitleCue(wrapSubtitleText(part1, maxCharsPerLine), cue.startMs, midMs - 30L))
                    splitList.add(SubtitleCue(wrapSubtitleText(part2, maxCharsPerLine), midMs, cue.startMs + dur))
                } else {
                    splitList.add(SubtitleCue(wrapSubtitleText(clean, maxCharsPerLine), cue.startMs, cue.startMs + dur))
                }
            } else {
                splitList.add(SubtitleCue(wrapSubtitleText(clean, maxCharsPerLine), cue.startMs, cue.startMs + dur))
            }
        }

        // Prevent overlap & guarantee min duration
        val refined = mutableListOf<SubtitleCue>()
        for (i in splitList.indices) {
            val cur = splitList[i]
            val start = if (refined.isNotEmpty()) maxOf(cur.startMs, refined.last().endMs + 30L) else cur.startMs
            val nextStart = splitList.getOrNull(i + 1)?.startMs
            var end = maxOf(cur.endMs, start + minDurationMs)
            if (nextStart != null && end > nextStart - 30L) {
                end = maxOf(start + 350L, nextStart - 30L)
            }
            refined.add(cur.copy(startMs = start, endMs = end))
        }
        return refined
    }

    fun findAndReplace(
        overlays: List<TextOverlayItem>,
        find: String,
        replace: String,
        ignoreCase: Boolean = true,
    ): Pair<List<TextOverlayItem>, Int> {
        if (find.isEmpty()) return overlays to 0
        var changedCount = 0
        val updated = overlays.map { item ->
            val newText = item.text.replace(find, replace, ignoreCase = ignoreCase)
            if (newText != item.text) {
                changedCount++
                item.copy(text = newText)
            } else {
                item
            }
        }
        return updated to changedCount
    }

    private fun toMs(h: String, m: String, s: String, ms: String): Long {
        val msNorm = ms.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        return ((h.toLongOrNull() ?: 0L) * 3600L +
            (m.toLongOrNull() ?: 0L) * 60L +
            (s.toLongOrNull() ?: 0L)) * 1000L + msNorm
    }
}
