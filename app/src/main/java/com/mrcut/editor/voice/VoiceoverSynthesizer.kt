package com.mrcut.editor.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

enum class VoiceEngineMode(val label: String) {
    VIENEU_NANO("VieNeu AI (Bóng AI)"),
    SYSTEM_TTS("Giọng máy Android"),
}

data class SynthesizedCue(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class VoiceoverResult(
    val audioFile: File,
    val totalDurationMs: Long,
    val cues: List<SynthesizedCue>,
)

/**
 * Synthesizes multi-line scripts into a stitched 24kHz WAV track + exact subtitle timings.
 * Supports BongAI's VieNeu-TTS v3 Nano (11 voices + MP3 clone) AND Android System TTS fallback.
 */
object VoiceoverSynthesizer {

    suspend fun synthesizeLines(
        context: Context,
        lines: List<String>,
        engine: VoiceEngineMode,
        nanoVoiceId: String,
        rate: Float,
        localeTag: String = "vi-VN",
        onProgress: (String) -> Unit,
    ): VoiceoverResult = withContext(Dispatchers.IO) {
        val cleanLines = lines.map { it.trim() }.filter { it.any(Char::isLetterOrDigit) }
        if (cleanLines.isEmpty()) throw IOException("Chưa có nội dung để tạo giọng nói")

        val workDir = File(context.cacheDir, "voiceover_${System.currentTimeMillis()}").apply { mkdirs() }
        val segFiles = mutableListOf<File>()

        try {
            val useNano = engine == VoiceEngineMode.VIENEU_NANO && NanoModels.hasSynth(context)
            if (engine == VoiceEngineMode.VIENEU_NANO && !NanoModels.hasSynth(context)) {
                throw IOException("Chưa tải gói model VieNeu Offline (~270 MB). Bấm 'Tải gói VieNeu' hoặc chọn 'Giọng máy Android'.")
            }

            if (useNano) {
                cleanLines.forEachIndexed { idx, line ->
                    withContext(Dispatchers.Main) {
                        onProgress("VieNeu đang đọc câu ${idx + 1}/${cleanLines.size}…")
                    }
                    val segOut = File(workDir, "seg_$idx.wav")
                    VieNeuNano.synthToWav(
                        ctx = context,
                        text = line,
                        voiceId = nanoVoiceId,
                        speed = rate.coerceIn(0.6f, 1.8f),
                        steps = 10,
                        outFile = segOut,
                    )
                    segFiles.add(segOut)
                }
            } else {
                val tts = createSystemTts(context, localeTag, rate)
                try {
                    cleanLines.forEachIndexed { idx, line ->
                        withContext(Dispatchers.Main) {
                            onProgress("Giọng máy đang tạo câu ${idx + 1}/${cleanLines.size}…")
                        }
                        val segOut = File(workDir, "seg_$idx.wav")
                        synthesizeSystemSegment(tts, line, segOut)
                        segFiles.add(segOut)
                    }
                } finally {
                    runCatching { tts.shutdown() }
                }
            }

            val voiceDir = File(context.filesDir, "voiceovers").apply { mkdirs() }
            val finalWav = File(voiceDir, "mrcut_vo_${System.currentTimeMillis()}.wav")
            val timings = AudioDsp.stitchWavSegments(
                segments = segFiles,
                gapMs = 240L,
                outFile = finalWav,
                targetSr = VieNeuNano.SAMPLE_RATE,
            )

            val cues = cleanLines.mapIndexed { idx, text ->
                val (s, e) = timings.getOrElse(idx) { 0L to 1500L }
                SynthesizedCue(text = text, startMs = s, endMs = e)
            }
            val totalMs = timings.lastOrNull()?.second ?: 1500L
            VoiceoverResult(finalWav, totalMs, cues)
        } finally {
            runCatching { workDir.deleteRecursively() }
        }
    }

    /**
     * Synthesizes time-coded subtitle cues for 1-Tap Auto-Dubbing:
     * auto-adjusts speech rate (up to 1.35x) if a translated line is long relative to its slot,
     * and places each WAV segment at its exact [startMs] timeline timestamp.
     */
    suspend fun synthesizeTimedCues(
        context: Context,
        cues: List<com.mrcut.editor.engine.SubtitleCue>,
        totalVideoDurationMs: Long,
        engine: VoiceEngineMode,
        nanoVoiceId: String,
        baseRate: Float,
        localeTag: String = "vi-VN",
        onProgress: (String) -> Unit,
    ): Pair<File, Long> = withContext(Dispatchers.IO) {
        val validCues = cues.filter { it.text.any(Char::isLetterOrDigit) }
        if (validCues.isEmpty()) throw IOException("Không có câu phụ đề nào để lồng tiếng")

        val useNano = engine == VoiceEngineMode.VIENEU_NANO && NanoModels.hasSynth(context)
        val workDir = File(context.cacheDir, "autodub_${System.currentTimeMillis()}").apply { mkdirs() }
        val timedFiles = mutableListOf<Pair<Long, File>>()

        try {
            val sysTts = if (!useNano) createSystemTts(context, localeTag, baseRate) else null
            try {
                validCues.forEachIndexed { idx, cue ->
                    // Use the first (or translated) spoken line cleanly
                    val spokenText = cue.text.replace('\n', ' ').trim()
                    val slotSec = ((cue.endMs - cue.startMs).coerceAtLeast(600L)) / 1000f
                    val estNormalSec = (spokenText.length / 13.5f).coerceAtLeast(0.6f)
                    val adaptiveRate = (baseRate * (estNormalSec / slotSec).coerceIn(1.0f, 1.35f)).coerceIn(0.75f, 1.65f)

                    withContext(Dispatchers.Main) {
                        onProgress("Auto Dub câu ${idx + 1}/${validCues.size}…")
                    }
                    val segOut = File(workDir, "dub_$idx.wav")
                    if (useNano) {
                        VieNeuNano.synthToWav(
                            ctx = context,
                            text = spokenText,
                            voiceId = nanoVoiceId,
                            speed = adaptiveRate,
                            steps = 8,
                            outFile = segOut,
                        )
                    } else {
                        sysTts!!.setSpeechRate(adaptiveRate)
                        synthesizeSystemSegment(sysTts, spokenText, segOut)
                    }
                    timedFiles.add(cue.startMs to segOut)
                }
            } finally {
                runCatching { sysTts?.shutdown() }
            }

            val voiceDir = File(context.filesDir, "voiceovers").apply { mkdirs() }
            val finalWav = File(voiceDir, "mrcut_autodub_${System.currentTimeMillis()}.wav")
            val finalDur = AudioDsp.stitchTimedWavSegments(
                timedSegments = timedFiles,
                totalDurationMs = totalVideoDurationMs,
                outFile = finalWav,
                targetSr = VieNeuNano.SAMPLE_RATE,
            )
            finalWav to finalDur
        } finally {
            runCatching { workDir.deleteRecursively() }
        }
    }

    private suspend fun createSystemTts(context: Context, localeTag: String, rate: Float): TextToSpeech {
        val ready = CompletableDeferred<Boolean>()
        var instance: TextToSpeech? = null
        withContext(Dispatchers.Main) {
            instance = TextToSpeech(context.applicationContext) { status ->
                ready.complete(status == TextToSpeech.SUCCESS)
            }
        }
        val ok = withTimeout(10_000L) { ready.await() }
        val tts = instance ?: throw IOException("Không khởi tạo được TextToSpeech")
        if (!ok) {
            tts.shutdown()
            throw IOException("Thiết bị chưa sẵn sàng giọng đọc Android")
        }
        val locale = Locale.forLanguageTag(localeTag)
        tts.language = locale
        tts.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
        return tts
    }

    private suspend fun synthesizeSystemSegment(tts: TextToSpeech, text: String, outFile: File) {
        val uttId = UUID.randomUUID().toString()
        val done = CompletableDeferred<Boolean>()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == uttId) done.complete(true)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == uttId) done.complete(false)
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == uttId) done.complete(false)
            }
        })
        val res = tts.synthesizeToFile(text, Bundle(), outFile, uttId)
        if (res != TextToSpeech.SUCCESS) throw IOException("Lỗi tạo giọng đọc cho câu: ${text.take(24)}")
        val ok = withTimeout(25_000L) { done.await() }
        if (!ok || !outFile.exists() || outFile.length() < 64) {
            throw IOException("Không xuất được âm thanh giọng máy")
        }
    }
}
