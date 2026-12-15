package com.mrcut.editor.voice

import android.content.Context
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class BuiltInSfx(val label: String, val emoji: String) {
    WHOOSH("Whoosh", "💨"),
    POP("Pop chữ", "🫧"),
    DING("Ding!", "🔔"),
    BEEP("Beep che", "🔇"),
    BASS_DROP("Bass Drop", "💥"),
    CLICK("Click ảnh", "📸"),
}

/**
 * Pure-Kotlin 24 kHz DSP SFX generator (zero APK asset bloat).
 */
object SfxGenerator {

    private const val SR = 24_000

    fun getOrCreateWav(context: Context, sfx: BuiltInSfx): Pair<File, Long> {
        val dir = File(context.filesDir, "sfx").apply { mkdirs() }
        val file = File(dir, "sfx_${sfx.name.lowercase()}.wav")
        val samples = when (sfx) {
            BuiltInSfx.WHOOSH -> genWhoosh()
            BuiltInSfx.POP -> genPop()
            BuiltInSfx.DING -> genDing()
            BuiltInSfx.BEEP -> genBeep()
            BuiltInSfx.BASS_DROP -> genBassDrop()
            BuiltInSfx.CLICK -> genClick()
        }
        if (!file.exists() || file.length() < 100) {
            AudioDsp.writeWav(file, samples, SR)
        }
        val durMs = (samples.size * 1000L) / SR
        return file to durMs
    }

    private fun genWhoosh(): FloatArray {
        val n = (SR * 0.65).toInt()
        val rng = Random(42)
        var lp = 0f
        return FloatArray(n) { i ->
            val t = i.toFloat() / n
            val env = sin(PI * t).toFloat().let { it * it }
            val alpha = (0.04f + 0.35f * sin(PI * t).toFloat()).coerceIn(0.02f, 0.5f)
            val noise = rng.nextFloat() * 2f - 1f
            lp += alpha * (noise - lp)
            (lp * env * 1.4f).coerceIn(-0.95f, 0.95f)
        }
    }

    private fun genPop(): FloatArray {
        val n = (SR * 0.16).toInt()
        var phase = 0.0
        return FloatArray(n) { i ->
            val t = i.toFloat() / n
            val freq = 260.0 + 780.0 * t * t
            phase += 2.0 * PI * freq / SR
            val env = exp(-t * 14.0).toFloat() * sin(PI * minOf(1f, t * 6f)).toFloat()
            (sin(phase).toFloat() * env * 0.9f).coerceIn(-0.95f, 0.95f)
        }
    }

    private fun genDing(): FloatArray {
        val n = (SR * 0.90).toInt()
        return FloatArray(n) { i ->
            val sec = i.toDouble() / SR
            val env = exp(-sec * 5.2).toFloat()
            val sig = 0.65 * sin(2 * PI * 1318.5 * sec) +
                0.25 * sin(2 * PI * 2637.0 * sec) +
                0.10 * sin(2 * PI * 3955.5 * sec)
            (sig.toFloat() * env * 0.85f).coerceIn(-0.95f, 0.95f)
        }
    }

    private fun genBeep(): FloatArray {
        val n = (SR * 0.45).toInt()
        return FloatArray(n) { i ->
            val sec = i.toDouble() / SR
            val fade = when {
                i < 240 -> i / 240f
                i > n - 240 -> (n - i) / 240f
                else -> 1f
            }
            (sin(2 * PI * 1000.0 * sec).toFloat() * fade * 0.72f).coerceIn(-0.95f, 0.95f)
        }
    }

    private fun genBassDrop(): FloatArray {
        val n = (SR * 0.85).toInt()
        var phase = 0.0
        return FloatArray(n) { i ->
            val t = i.toFloat() / n
            val freq = 130.0 * exp(-t * 1.45) + 34.0
            phase += 2.0 * PI * freq / SR
            val env = exp(-t * 2.8).toFloat()
            (sin(phase).toFloat() * env * 0.95f).coerceIn(-0.95f, 0.95f)
        }
    }

    private fun genClick(): FloatArray {
        val n = (SR * 0.12).toInt()
        val rng = Random(7)
        return FloatArray(n) { i ->
            val t = i.toFloat() / n
            val env = exp(-t * 36.0).toFloat()
            val click = (rng.nextFloat() * 2f - 1f) * 0.6f + sin(2 * PI * 2400.0 * i / SR).toFloat() * 0.4f
            (click * env * 0.95f).coerceIn(-0.95f, 0.95f)
        }
    }
}
