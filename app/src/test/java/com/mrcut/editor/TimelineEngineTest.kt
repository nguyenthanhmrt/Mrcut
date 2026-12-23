package com.mrcut.editor

import com.mrcut.editor.engine.SubtitleEngine
import com.mrcut.editor.engine.TimelineEngine
import com.mrcut.editor.engine.TranslatorEngine
import com.mrcut.editor.model.MrcutProject
import com.mrcut.editor.model.VideoClip
import org.junit.Assert.*
import org.junit.Test

class TimelineEngineTest {

    private fun sampleProject(): MrcutProject {
        val c1 = VideoClip(id = "c1", uriString = "file:///a.mp4", displayName = "a.mp4", sourceDurationMs = 10_000L)
        val c2 = VideoClip(id = "c2", uriString = "file:///b.mp4", displayName = "b.mp4", sourceDurationMs = 6_000L, speed = 2.0f)
        return MrcutProject(id = "p1", name = "Test", clips = listOf(c1, c2))
    }

    @Test
    fun totalDurationAccountsForSpeedAndTrim() {
        val proj = sampleProject()
        // c1 = 10_000ms, c2 = 6_000ms / 2.0 = 3_000ms -> 13_000ms
        assertEquals(13_000L, proj.totalDurationMs)
    }

    @Test
    fun locatePlayheadAcrossClips() {
        val proj = sampleProject()
        val loc1 = TimelineEngine.locatePlayhead(proj, 4_000L)!!
        assertEquals("c1", loc1.clip.id)
        assertEquals(4_000L, loc1.sourcePositionMs)

        val loc2 = TimelineEngine.locatePlayhead(proj, 11_500L)!!
        assertEquals("c2", loc2.clip.id)
        // 1_500ms into c2 at 2x speed = 3_000ms source offset
        assertEquals(3_000L, loc2.sourcePositionMs)
    }

    @Test
    fun splitAtPlayheadPreservesTotalDuration() {
        val proj = sampleProject()
        val split = TimelineEngine.splitAtPlayhead(proj, 4_000L)
        assertNotNull(split)
        assertEquals(3, split!!.clips.size)
        assertEquals(4_000L, split.clips[0].trimEndMs)
        assertEquals(4_000L, split.clips[1].trimStartMs)
        assertEquals(10_000L, split.clips[1].trimEndMs)
        assertEquals(proj.totalDurationMs, split.totalDurationMs)
    }

    @Test
    fun splitNearEdgeReturnsNull() {
        val proj = sampleProject()
        assertNull(TimelineEngine.splitAtPlayhead(proj, 50L))
    }

    @Test
    fun trimDuplicateMoveAndDeleteWork() {
        val proj = sampleProject()
        val trimmed = TimelineEngine.trimClip(proj, "c1", 1_000L, 5_000L)
        assertEquals(4_000L, trimmed.clips[0].effectiveDurationMs)

        val duped = TimelineEngine.duplicateClip(trimmed, "c1")
        assertEquals(3, duped.clips.size)

        val moved = TimelineEngine.moveClip(duped, "c2", -1)
        assertEquals("c2", moved.clips[1].id)

        val deleted = TimelineEngine.deleteClip(moved, "c2")
        assertEquals(2, deleted.clips.size)
    }

    @Test
    fun timecodeFormatting() {
        assertEquals("00:00.0", TimelineEngine.formatTimecode(0L))
        assertEquals("01:05.3", TimelineEngine.formatTimecode(65_340L))
        assertEquals("00:15", TimelineEngine.formatShortDuration(15_000L))
    }

    @Test
    fun srtParsingAndScriptDistribution() {
        val sampleSrt = """
            1
            00:00:01,000 --> 00:00:03,500
            Xin chào Mrcut!

            2
            00:00:04,000 --> 00:00:06,200
            Dịch và chèn phụ đề tự động.
        """.trimIndent()
        val cues = SubtitleEngine.parseSrt(sampleSrt)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].startMs)
        assertEquals(3500L, cues[0].endMs)
        assertEquals("Xin chào Mrcut!", cues[0].text)

        val split = SubtitleEngine.splitScriptIntoLines("Câu một. Câu hai!\nCâu ba")
        assertEquals(3, split.size)
        val dist = SubtitleEngine.distributeLinesOnTimeline(split, 0L, 6000L)
        assertEquals(3, dist.size)
        assertEquals(6000L, dist.last().endMs)
    }

    @Test
    fun viG2pNumberNormalization() {
        assertEquals("một trăm hai mươi lăm", com.mrcut.editor.voice.ViG2p.numberToVi(125L))
        assertEquals("hai nghìn không trăm hai mươi sáu", com.mrcut.editor.voice.ViG2p.numberToVi(2026L))
    }

    @Test
    fun srtExportRoundTrip() {
        val overlays = SubtitleEngine.cuesToTextOverlays(
            listOf(
                com.mrcut.editor.engine.SubtitleCue("Xin chào", 1_000L, 3_250L),
                com.mrcut.editor.engine.SubtitleCue("Mrcut Pro\nSong ngữ", 3_500L, 6_000L),
            )
        )
        val srt = SubtitleEngine.exportSrt(overlays)
        val reparsed = SubtitleEngine.parseSrt(srt)
        assertEquals(2, reparsed.size)
        assertEquals(1_000L, reparsed[0].startMs)
        assertEquals(3_250L, reparsed[0].endMs)
        assertEquals("Mrcut Pro\nSong ngữ", reparsed[1].text)
    }

    @Test
    fun smartWrapAndFindReplace() {
        val wrapped = SubtitleEngine.wrapSubtitleText(
            "Đây là một câu phụ đề rất dài cần được tự động ngắt dòng gọn đẹp cho khung dọc",
            maxCharsPerLine = 32,
        )
        assertTrue(wrapped.contains('\n'))
        assertTrue(wrapped.lines().all { it.length <= 36 })

        val overlays = SubtitleEngine.cuesToTextOverlays(
            listOf(
                com.mrcut.editor.engine.SubtitleCue("Xin chào CapCut", 0L, 2000L),
                com.mrcut.editor.engine.SubtitleCue("Dùng capcut dựng phim", 2000L, 4000L),
            )
        )
        val (replaced, count) = SubtitleEngine.findAndReplace(overlays, "capcut", "Mrcut")
        assertEquals(2, count)
        assertEquals("Xin chào Mrcut", replaced[0].text)
        assertEquals("Dùng Mrcut dựng phim", replaced[1].text)
    }

    @Test
    fun subtitleRefinerHallucinationFilterAndGlossary() {
        val raw = listOf(
            com.mrcut.editor.engine.SubtitleCue("Thank you for watching.", 0L, 1500L),
            com.mrcut.editor.engine.SubtitleCue("Xin chào mọi người hôm nay mình sẽ hướng dẫn chỉnh sửa video cực nhanh và cực mượt trên điện thoại", 1000L, 8000L),
            com.mrcut.editor.engine.SubtitleCue("Câu tiếp theo", 7500L, 8000L),
            com.mrcut.editor.engine.SubtitleCue("Câu tiếp theo", 8100L, 9000L),
        )
        val filtered = com.mrcut.editor.engine.AutoSubEngine.filterHallucinations(raw)
        assertEquals(2, filtered.size) // stripped phantom + duplicate

        val refined = SubtitleEngine.refineSubtitles(filtered, maxCharsPerLine = 32, maxDurationMs = 5500L, minDurationMs = 800L)
        assertTrue(refined.size >= 3) // long cue split cleanly into 2
        for (i in 1 until refined.size) {
            assertTrue(refined[i].startMs > refined[i - 1].endMs) // zero overlap
        }

        val glossary = TranslatorEngine.parseGlossary("Mrcut=Mrcut, CapCut:CapCut")
        assertEquals(2, glossary.size)
        assertEquals("Mrcut" to "Mrcut", glossary[0])
    }

    @Test
    fun lameMp3EncoderProducesValidMp3Frames() {
        val sr = 24_000
        val samples = FloatArray(sr / 2) { i ->
            kotlin.math.sin(2.0 * Math.PI * 440.0 * i / sr).toFloat() * 0.5f
        }
        val out = java.io.File.createTempFile("mrcut_test_", ".mp3")
        try {
            com.mrcut.editor.engine.AudioConverterEngine.encodeMp3Lame(
                left = samples,
                right = null,
                sampleRate = sr,
                bitrateKbps = 64,
                outFile = out,
            )
            val bytes = out.readBytes()
            assertTrue("MP3 output too small: ${bytes.size}", bytes.size > 2000)
            // Verify standard MPEG audio frame sync (0xFF followed by 0xE0..0xFF)
            assertEquals(0xFF, bytes[0].toInt() and 0xFF)
            assertTrue((bytes[1].toInt() and 0xE0) == 0xE0)
        } finally {
            out.delete()
        }
    }
}
