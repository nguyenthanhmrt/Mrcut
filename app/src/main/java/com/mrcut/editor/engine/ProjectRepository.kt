package com.mrcut.editor.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import com.mrcut.editor.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class InspectedMedia(
    val uriString: String,
    val displayName: String,
    val durationMs: Long,
)

class ProjectRepository(private val context: Context) {

    private val projectsFile: File
        get() = File(context.filesDir, "mrcut_projects.json")

    // Dynamic byte-sized LRU cache (up to 48 MB on 12GB RAM flagship devices for zero-stutter filmstrips)
    private val thumbCache = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024L) / 10L).toInt().coerceIn(8 * 1024, 48 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    suspend fun loadProjects(): List<MrcutProject> = withContext(Dispatchers.IO) {
        if (!projectsFile.exists()) return@withContext emptyList()
        runCatching {
            val raw = projectsFile.readText()
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    add(projectFromJson(arr.getJSONObject(i)))
                }
            }.sortedByDescending { it.updatedAtMs }
        }.getOrDefault(emptyList())
    }

    suspend fun saveProject(project: MrcutProject): List<MrcutProject> = withContext(Dispatchers.IO) {
        val current = loadProjects().toMutableList()
        val idx = current.indexOfFirst { it.id == project.id }
        val stamped = project.copy(updatedAtMs = System.currentTimeMillis())
        if (idx >= 0) {
            current[idx] = stamped
        } else {
            current.add(0, stamped)
        }
        val sorted = current.sortedByDescending { it.updatedAtMs }
        persistList(sorted)
        sorted
    }

    suspend fun deleteProject(projectId: String): List<MrcutProject> = withContext(Dispatchers.IO) {
        val filtered = loadProjects().filterNot { it.id == projectId }
        persistList(filtered)
        filtered
    }

    private fun persistList(projects: List<MrcutProject>) {
        val arr = JSONArray()
        projects.forEach { arr.put(projectToJson(it)) }
        projectsFile.writeText(arr.toString())
    }

    suspend fun inspectMedia(uri: Uri): InspectedMedia = withContext(Dispatchers.IO) {
        val name = queryDisplayName(uri) ?: "clip_${System.currentTimeMillis() % 10000}.mp4"
        var duration = 5000L
        val retriever = MediaMetadataRetriever()
        try {
            if (uri.scheme == "file" && uri.path != null) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            duration = durStr?.toLongOrNull()?.coerceAtLeast(300L) ?: 5000L
        } catch (_: Throwable) {
            duration = 5000L
        } finally {
            runCatching { retriever.release() }
        }
        InspectedMedia(
            uriString = uri.toString(),
            displayName = name,
            durationMs = duration,
        )
    }

    suspend fun extractCoverThumbnail(uriString: String): Bitmap? = withContext(Dispatchers.IO) {
        val key = "cover:$uriString"
        thumbCache.get(key)?.let { return@withContext it }
        val uri = Uri.parse(uriString)
        val retriever = MediaMetadataRetriever()
        try {
            if (uri.scheme == "file" && uri.path != null) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            val frame = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (frame != null) {
                val scaled = scaleBitmap(frame, 180)
                if (scaled !== frame) frame.recycle()
                thumbCache.put(key, scaled)
                return@withContext scaled
            }
            null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun extractFilmstrip(
        uriString: String,
        trimStartMs: Long,
        trimEndMs: Long,
        frameCount: Int,
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val count = frameCount.coerceIn(1, 8)
        val uri = Uri.parse(uriString)
        val retriever = MediaMetadataRetriever()
        val result = mutableListOf<Bitmap>()
        try {
            if (uri.scheme == "file" && uri.path != null) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            val span = (trimEndMs - trimStartMs).coerceAtLeast(100L)
            for (i in 0 until count) {
                val timeMs = trimStartMs + (span * i) / count.coerceAtLeast(1)
                val cacheKey = "strip:$uriString:${timeMs / 250}"
                val cached = thumbCache.get(cacheKey)
                if (cached != null) {
                    result.add(cached)
                } else {
                    val bmp = retriever.getFrameAtTime(
                        timeMs * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    )
                    if (bmp != null) {
                        val scaled = scaleBitmap(bmp, 96)
                        if (scaled !== bmp) bmp.recycle()
                        thumbCache.put(cacheKey, scaled)
                        result.add(scaled)
                    }
                }
            }
        } catch (_: Throwable) {
            // Best-effort thumbnails
        } finally {
            runCatching { retriever.release() }
        }
        result
    }

    private fun scaleBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment
    }

    companion object {
        fun projectToJson(p: MrcutProject): JSONObject = JSONObject().apply {
            put("id", p.id)
            put("name", p.name)
            put("createdAtMs", p.createdAtMs)
            put("updatedAtMs", p.updatedAtMs)
            put("aspectRatio", p.aspectRatio.name)
            put("blurBackground", p.blurBackground)
            put("autoDuckingEnabled", p.autoDuckingEnabled)

            val clipsArr = JSONArray()
            p.clips.forEach { c ->
                clipsArr.put(JSONObject().apply {
                    put("id", c.id)
                    put("uriString", c.uriString)
                    put("displayName", c.displayName)
                    put("sourceDurationMs", c.sourceDurationMs)
                    put("trimStartMs", c.trimStartMs)
                    put("trimEndMs", c.trimEndMs)
                    put("speed", c.speed.toDouble())
                    put("volume", c.volume.toDouble())
                    put("isMuted", c.isMuted)
                    put("rotationDegrees", c.rotationDegrees)
                    put("flipHorizontal", c.flipHorizontal)
                    put("filter", c.filter.name)
                    put("filterIntensity", c.filterIntensity.toDouble())
                    put("brightness", c.brightness.toDouble())
                    put("contrast", c.contrast.toDouble())
                    put("saturation", c.saturation.toDouble())
                    put("transitionOut", c.transitionOut.name)
                    put("transitionDurationMs", c.transitionDurationMs)
                })
            }
            put("clips", clipsArr)

            val textArr = JSONArray()
            p.textOverlays.forEach { t ->
                textArr.put(JSONObject().apply {
                    put("id", t.id)
                    put("text", t.text)
                    put("startMs", t.startMs)
                    put("endMs", t.endMs)
                    put("xFraction", t.xFraction.toDouble())
                    put("yFraction", t.yFraction.toDouble())
                    put("fontSizeSp", t.fontSizeSp.toDouble())
                    put("style", t.style.name)
                    put("animation", t.animation.name)
                    put("fontFamily", t.fontFamily.name)
                    t.customTextColor?.let { put("customTextColor", it) }
                    put("karaokeEnabled", t.karaokeEnabled)
                    put("highlightColorHex", t.highlightColorHex)
                })
            }
            put("textOverlays", textArr)

            val imgArr = JSONArray()
            p.imageOverlays.forEach { img ->
                imgArr.put(JSONObject().apply {
                    put("id", img.id)
                    put("uriString", img.uriString)
                    put("startMs", img.startMs)
                    put("endMs", img.endMs)
                    put("xFraction", img.xFraction.toDouble())
                    put("yFraction", img.yFraction.toDouble())
                    put("scale", img.scale.toDouble())
                    put("opacity", img.opacity.toDouble())
                })
            }
            put("imageOverlays", imgArr)

            val stickerArr = JSONArray()
            p.stickerOverlays.forEach { s ->
                stickerArr.put(JSONObject().apply {
                    put("id", s.id)
                    put("emoji", s.emoji)
                    put("startMs", s.startMs)
                    put("endMs", s.endMs)
                    put("xFraction", s.xFraction.toDouble())
                    put("yFraction", s.yFraction.toDouble())
                    put("scale", s.scale.toDouble())
                })
            }
            put("stickerOverlays", stickerArr)

            p.audioTrack?.let { a ->
                put("audioTrack", audioToJson(a))
            }
            p.voiceoverTrack?.let { v ->
                put("voiceoverTrack", audioToJson(v))
            }
        }

        private fun audioToJson(a: AudioTrackItem): JSONObject = JSONObject().apply {
            put("id", a.id)
            put("uriString", a.uriString)
            put("displayName", a.displayName)
            put("sourceDurationMs", a.sourceDurationMs)
            put("startOnTimelineMs", a.startOnTimelineMs)
            put("trimStartMs", a.trimStartMs)
            put("trimEndMs", a.trimEndMs)
            put("volume", a.volume.toDouble())
        }

        private fun audioFromJson(a: JSONObject): AudioTrackItem {
            val dur = a.optLong("sourceDurationMs", 10000L)
            return AudioTrackItem(
                id = a.optString("id"),
                uriString = a.optString("uriString"),
                displayName = a.optString("displayName", "Audio"),
                sourceDurationMs = dur,
                startOnTimelineMs = a.optLong("startOnTimelineMs", 0L),
                trimStartMs = a.optLong("trimStartMs", 0L),
                trimEndMs = a.optLong("trimEndMs", dur),
                volume = a.optDouble("volume", 0.8).toFloat(),
            )
        }

        fun projectFromJson(o: JSONObject): MrcutProject {
            val clips = mutableListOf<VideoClip>()
            val clipsArr = o.optJSONArray("clips") ?: JSONArray()
            for (i in 0 until clipsArr.length()) {
                val c = clipsArr.getJSONObject(i)
                val dur = c.optLong("sourceDurationMs", 5000L)
                clips.add(
                    VideoClip(
                        id = c.optString("id"),
                        uriString = c.optString("uriString"),
                        displayName = c.optString("displayName", "Clip"),
                        sourceDurationMs = dur,
                        trimStartMs = c.optLong("trimStartMs", 0L),
                        trimEndMs = c.optLong("trimEndMs", dur),
                        speed = c.optDouble("speed", 1.0).toFloat(),
                        volume = c.optDouble("volume", 1.0).toFloat(),
                        isMuted = c.optBoolean("isMuted", false),
                        rotationDegrees = c.optInt("rotationDegrees", 0),
                        flipHorizontal = c.optBoolean("flipHorizontal", false),
                        filter = runCatching { FilterPreset.valueOf(c.optString("filter", "NONE")) }
                            .getOrDefault(FilterPreset.NONE),
                        filterIntensity = c.optDouble("filterIntensity", 1.0).toFloat(),
                        brightness = c.optDouble("brightness", 0.0).toFloat(),
                        contrast = c.optDouble("contrast", 0.0).toFloat(),
                        saturation = c.optDouble("saturation", 0.0).toFloat(),
                        transitionOut = runCatching { TransitionType.valueOf(c.optString("transitionOut", "NONE")) }
                            .getOrDefault(TransitionType.NONE),
                        transitionDurationMs = c.optLong("transitionDurationMs", 500L),
                    )
                )
            }

            val texts = mutableListOf<TextOverlayItem>()
            val textArr = o.optJSONArray("textOverlays") ?: JSONArray()
            for (i in 0 until textArr.length()) {
                val t = textArr.getJSONObject(i)
                texts.add(
                    TextOverlayItem(
                        id = t.optString("id"),
                        text = t.optString("text", ""),
                        startMs = t.optLong("startMs", 0L),
                        endMs = t.optLong("endMs", 3000L),
                        xFraction = t.optDouble("xFraction", 0.5).toFloat(),
                        yFraction = t.optDouble("yFraction", 0.72).toFloat(),
                        fontSizeSp = t.optDouble("fontSizeSp", 26.0).toFloat(),
                        style = runCatching { TextStylePreset.valueOf(t.optString("style", "CLASSIC_OUTLINE")) }
                            .getOrDefault(TextStylePreset.CLASSIC_OUTLINE),
                        animation = runCatching { TextAnimation.valueOf(t.optString("animation", "NONE")) }
                            .getOrDefault(TextAnimation.NONE),
                        fontFamily = runCatching { TextFontFamily.valueOf(t.optString("fontFamily", "DEFAULT")) }
                            .getOrDefault(TextFontFamily.DEFAULT),
                        customTextColor = if (t.has("customTextColor")) t.optLong("customTextColor") else null,
                        karaokeEnabled = t.optBoolean("karaokeEnabled", false),
                        highlightColorHex = t.optLong("highlightColorHex", 0xFFFACC15),
                    )
                )
            }

            val images = mutableListOf<ImageOverlayItem>()
            val imgArr = o.optJSONArray("imageOverlays") ?: JSONArray()
            for (i in 0 until imgArr.length()) {
                val im = imgArr.getJSONObject(i)
                images.add(
                    ImageOverlayItem(
                        id = im.optString("id"),
                        uriString = im.optString("uriString"),
                        startMs = im.optLong("startMs", 0L),
                        endMs = im.optLong("endMs", 5000L),
                        xFraction = im.optDouble("xFraction", 0.78).toFloat(),
                        yFraction = im.optDouble("yFraction", 0.18).toFloat(),
                        scale = im.optDouble("scale", 0.35).toFloat(),
                        opacity = im.optDouble("opacity", 0.92).toFloat(),
                    )
                )
            }

            val stickers = mutableListOf<StickerOverlayItem>()
            val stickerArr = o.optJSONArray("stickerOverlays") ?: JSONArray()
            for (i in 0 until stickerArr.length()) {
                val s = stickerArr.getJSONObject(i)
                stickers.add(
                    StickerOverlayItem(
                        id = s.optString("id"),
                        emoji = s.optString("emoji", "✨"),
                        startMs = s.optLong("startMs", 0L),
                        endMs = s.optLong("endMs", 3000L),
                        xFraction = s.optDouble("xFraction", 0.5).toFloat(),
                        yFraction = s.optDouble("yFraction", 0.35).toFloat(),
                        scale = s.optDouble("scale", 1.0).toFloat(),
                    )
                )
            }

            val audio = o.optJSONObject("audioTrack")?.let { audioFromJson(it) }
            val voiceover = o.optJSONObject("voiceoverTrack")?.let { audioFromJson(it) }

            return MrcutProject(
                id = o.optString("id"),
                name = o.optString("name", "Dự án"),
                createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
                aspectRatio = runCatching { AspectRatioPreset.valueOf(o.optString("aspectRatio", "PORTRAIT_9_16")) }
                    .getOrDefault(AspectRatioPreset.PORTRAIT_9_16),
                blurBackground = o.optBoolean("blurBackground", false),
                autoDuckingEnabled = o.optBoolean("autoDuckingEnabled", true),
                clips = clips,
                textOverlays = texts,
                imageOverlays = images,
                stickerOverlays = stickers,
                audioTrack = audio,
                voiceoverTrack = voiceover,
            )
        }
    }
}
