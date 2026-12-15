package com.mrcut.editor.engine

import com.mrcut.editor.model.*
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

data class PlayheadLocation(
    val clipIndex: Int,
    val clip: VideoClip,
    val clipTimelineStartMs: Long,
    val sourcePositionMs: Long,
)

object TimelineEngine {

    private const val MIN_CLIP_DURATION_MS = 200L

    fun locatePlayhead(project: MrcutProject, globalMs: Long): PlayheadLocation? {
        if (project.clips.isEmpty()) return null
        val clamped = globalMs.coerceIn(0L, project.totalDurationMs.coerceAtLeast(0L))
        var cursor = 0L
        project.clips.forEachIndexed { index, clip ->
            val end = cursor + clip.effectiveDurationMs
            if (clamped < end || index == project.clips.lastIndex) {
                val localTimelineMs = (clamped - cursor).coerceIn(0L, clip.effectiveDurationMs)
                val sourceOffsetMs = (localTimelineMs * clip.speed).toLong()
                val sourcePos = (clip.trimStartMs + sourceOffsetMs).coerceIn(clip.trimStartMs, clip.trimEndMs)
                return PlayheadLocation(
                    clipIndex = index,
                    clip = clip,
                    clipTimelineStartMs = cursor,
                    sourcePositionMs = sourcePos,
                )
            }
            cursor = end
        }
        return null
    }

    fun clipTimelineStartMs(project: MrcutProject, clipId: String): Long {
        var cursor = 0L
        for (clip in project.clips) {
            if (clip.id == clipId) return cursor
            cursor += clip.effectiveDurationMs
        }
        return 0L
    }

    fun splitAtPlayhead(project: MrcutProject, globalMs: Long): MrcutProject? {
        val loc = locatePlayhead(project, globalMs) ?: return null
        val clip = loc.clip
        val splitSourceMs = loc.sourcePositionMs
        if (splitSourceMs - clip.trimStartMs < MIN_CLIP_DURATION_MS ||
            clip.trimEndMs - splitSourceMs < MIN_CLIP_DURATION_MS
        ) {
            return null
        }

        val firstHalf = clip.copy(
            trimEndMs = splitSourceMs,
        )
        val secondHalf = clip.copy(
            id = UUID.randomUUID().toString(),
            trimStartMs = splitSourceMs,
        )
        val updatedClips = project.clips.toMutableList().apply {
            set(loc.clipIndex, firstHalf)
            add(loc.clipIndex + 1, secondHalf)
        }
        return project.copy(
            clips = updatedClips,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun trimClip(
        project: MrcutProject,
        clipId: String,
        newTrimStartMs: Long,
        newTrimEndMs: Long,
    ): MrcutProject {
        val updated = project.clips.map { clip ->
            if (clip.id != clipId) {
                clip
            } else {
                val clampedStart = newTrimStartMs.coerceIn(0L, (clip.sourceDurationMs - MIN_CLIP_DURATION_MS).coerceAtLeast(0L))
                val clampedEnd = newTrimEndMs.coerceIn(
                    (clampedStart + MIN_CLIP_DURATION_MS).coerceAtMost(clip.sourceDurationMs),
                    clip.sourceDurationMs,
                )
                clip.copy(trimStartMs = clampedStart, trimEndMs = clampedEnd)
            }
        }
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    fun updateClip(
        project: MrcutProject,
        clipId: String,
        transform: (VideoClip) -> VideoClip,
    ): MrcutProject {
        val updated = project.clips.map { if (it.id == clipId) transform(it) else it }
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    fun deleteClip(project: MrcutProject, clipId: String): MrcutProject {
        val updated = project.clips.filterNot { it.id == clipId }
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    fun duplicateClip(project: MrcutProject, clipId: String): MrcutProject {
        val idx = project.clips.indexOfFirst { it.id == clipId }
        if (idx < 0) return project
        val copy = project.clips[idx].copy(id = UUID.randomUUID().toString())
        val updated = project.clips.toMutableList().apply { add(idx + 1, copy) }
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    fun moveClip(project: MrcutProject, clipId: String, delta: Int): MrcutProject {
        val idx = project.clips.indexOfFirst { it.id == clipId }
        if (idx < 0) return project
        val target = (idx + delta).coerceIn(0, project.clips.lastIndex)
        if (target == idx) return project
        val updated = project.clips.toMutableList()
        val item = updated.removeAt(idx)
        updated.add(target, item)
        return project.copy(clips = updated, updatedAtMs = System.currentTimeMillis())
    }

    fun addTextOverlay(
        project: MrcutProject,
        text: String,
        atMs: Long,
        style: TextStylePreset = TextStylePreset.CLASSIC_OUTLINE,
    ): Pair<MrcutProject, TextOverlayItem> {
        val total = project.totalDurationMs.coerceAtLeast(3000L)
        val start = atMs.coerceIn(0L, (total - 500L).coerceAtLeast(0L))
        val end = (start + 3000L).coerceAtMost(total)
        val item = TextOverlayItem(
            text = text,
            startMs = start,
            endMs = end.coerceAtLeast(start + 500L),
            style = style,
        )
        val updated = project.copy(
            textOverlays = project.textOverlays + item,
            updatedAtMs = System.currentTimeMillis(),
        )
        return updated to item
    }

    fun updateTextOverlay(
        project: MrcutProject,
        id: String,
        transform: (TextOverlayItem) -> TextOverlayItem,
    ): MrcutProject {
        return project.copy(
            textOverlays = project.textOverlays.map { if (it.id == id) transform(it) else it },
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun deleteTextOverlay(project: MrcutProject, id: String): MrcutProject {
        return project.copy(
            textOverlays = project.textOverlays.filterNot { it.id == id },
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun addStickerOverlay(
        project: MrcutProject,
        emoji: String,
        atMs: Long,
    ): Pair<MrcutProject, StickerOverlayItem> {
        val total = project.totalDurationMs.coerceAtLeast(3000L)
        val start = atMs.coerceIn(0L, (total - 500L).coerceAtLeast(0L))
        val end = (start + 3000L).coerceAtMost(total)
        val item = StickerOverlayItem(
            emoji = emoji,
            startMs = start,
            endMs = end.coerceAtLeast(start + 500L),
        )
        val updated = project.copy(
            stickerOverlays = project.stickerOverlays + item,
            updatedAtMs = System.currentTimeMillis(),
        )
        return updated to item
    }

    fun updateStickerOverlay(
        project: MrcutProject,
        id: String,
        transform: (StickerOverlayItem) -> StickerOverlayItem,
    ): MrcutProject {
        return project.copy(
            stickerOverlays = project.stickerOverlays.map { if (it.id == id) transform(it) else it },
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun deleteStickerOverlay(project: MrcutProject, id: String): MrcutProject {
        return project.copy(
            stickerOverlays = project.stickerOverlays.filterNot { it.id == id },
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun formatTimecode(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalTenths = safe / 100L
        val tenths = totalTenths % 10
        val totalSeconds = totalTenths / 10
        val seconds = totalSeconds % 60
        val minutes = totalSeconds / 60
        return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }

    fun formatShortDuration(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSeconds = (safe / 1000.0).roundToInt()
        val seconds = totalSeconds % 60
        val minutes = totalSeconds / 60
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

object ColorMatrixHelper {
    /**
     * Produces a 4x5 Android ColorMatrix array reflecting the clip's FilterPreset + manual adjustments.
     * Used for real-time preview tinting while Media3 GL effects mirror the same values on export.
     */
    fun buildColorMatrix(clip: VideoClip): FloatArray {
        val intensity = clip.filterIntensity.coerceIn(0f, 1f)
        val preset = clip.filter

        val rScale = 1f + (preset.rScale - 1f) * intensity
        val gScale = 1f + (preset.gScale - 1f) * intensity
        val bScale = 1f + (preset.bScale - 1f) * intensity

        val totalContrast = (1f + clip.contrast + preset.contrastBoost * intensity).coerceIn(0.4f, 1.9f)
        val totalBrightness = ((clip.brightness + preset.brightnessBoost * intensity) * 255f).coerceIn(-128f, 128f)
        val totalSat = if (preset.isGrayscale) {
            (1f - intensity).coerceIn(0f, 1f)
        } else {
            (1f + clip.saturation + preset.saturationBoost * intensity).coerceIn(0f, 2f)
        }

        // Saturation matrix
        val invSat = 1f - totalSat
        val rLum = 0.213f * invSat
        val gLum = 0.715f * invSat
        val bLum = 0.072f * invSat

        val contrastOffset = 128f * (1f - totalContrast) + totalBrightness

        val m00 = (rLum + totalSat) * rScale * totalContrast
        val m01 = gLum * rScale * totalContrast
        val m02 = bLum * rScale * totalContrast

        val m10 = rLum * gScale * totalContrast
        val m11 = (gLum + totalSat) * gScale * totalContrast
        val m12 = bLum * gScale * totalContrast

        val m20 = rLum * bScale * totalContrast
        val m21 = gLum * bScale * totalContrast
        val m22 = (bLum + totalSat) * bScale * totalContrast

        return floatArrayOf(
            m00, m01, m02, 0f, contrastOffset,
            m10, m11, m12, 0f, contrastOffset,
            m20, m21, m22, 0f, contrastOffset,
            0f, 0f, 0f, 1f, 0f,
        )
    }
}
