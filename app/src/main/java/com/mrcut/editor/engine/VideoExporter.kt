package com.mrcut.editor.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.OverlaySettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.*
import androidx.media3.transformer.*
import com.mrcut.editor.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class VideoExporter(private val context: Context) {

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeTransformer: Transformer? = null
    private var progressRunnable: Runnable? = null

    fun reset() {
        cancel()
        _exportState.value = ExportState.Idle
    }

    fun cancel() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
        mainHandler.post {
            runCatching { activeTransformer?.cancel() }
            activeTransformer = null
        }
        if (_exportState.value is ExportState.Running) {
            _exportState.value = ExportState.Idle
        }
    }

    fun startExport(project: MrcutProject, config: ExportConfig) {
        if (project.clips.isEmpty()) {
            _exportState.value = ExportState.Error("Chưa có video nào để xuất.")
            return
        }
        cancel()
        _exportState.value = ExportState.Running(0.02f, "Đang chuẩn bị bộ mã hóa...")

        val cacheDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tempFile = File(cacheDir, "Mrcut_$stamp.mp4")
        if (tempFile.exists()) tempFile.delete()

        val (outW, outH) = computeOutputDimensions(project.aspectRatio, config.resolution)

        mainHandler.post {
            try {
                val composition = buildComposition(project, outW, outH)
                val transformer = Transformer.Builder(context)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            stopProgressPolling()
                            activeTransformer = null
                            _exportState.value = ExportState.Running(0.96f, "Đang lưu vào Thư viện...")
                            Thread {
                                val saved = saveToGallery(tempFile, "Mrcut_$stamp.mp4")
                                if (saved != null) {
                                    _exportState.value = ExportState.Success(
                                        outputUri = saved.first.toString(),
                                        displayPath = saved.second,
                                        sizeBytes = tempFile.length(),
                                    )
                                } else {
                                    _exportState.value = ExportState.Error("Không thể lưu video vào thư viện.")
                                }
                            }.start()
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            stopProgressPolling()
                            activeTransformer = null
                            _exportState.value = ExportState.Error(
                                exportException.localizedMessage ?: "Lỗi xuất video (${exportException.errorCodeName})",
                            )
                        }
                    })
                    .build()

                activeTransformer = transformer
                transformer.start(composition, tempFile.absolutePath)
                startProgressPolling(transformer)
            } catch (t: Throwable) {
                stopProgressPolling()
                activeTransformer = null
                _exportState.value = ExportState.Error(t.localizedMessage ?: "Không thể khởi chạy xuất video.")
            }
        }
    }

    private fun startProgressPolling(transformer: Transformer) {
        val holder = ProgressHolder()
        val runnable = object : Runnable {
            override fun run() {
                val state = transformer.getProgress(holder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val pct = (holder.progress / 100f).coerceIn(0.02f, 0.95f)
                    _exportState.value = ExportState.Running(
                        progress = pct,
                        statusText = "Đang xuất video... ${(pct * 100).roundToInt()}%",
                    )
                } else if (state == Transformer.PROGRESS_STATE_WAITING_FOR_AVAILABILITY) {
                    _exportState.value = ExportState.Running(0.05f, "Đang xử lý khung hình...")
                }
                if (activeTransformer === transformer) {
                    mainHandler.postDelayed(this, 120L)
                }
            }
        }
        progressRunnable = runnable
        mainHandler.postDelayed(runnable, 120L)
    }

    private fun stopProgressPolling() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
    }

    private fun computeOutputDimensions(
        ratio: AspectRatioPreset,
        res: ExportResolution,
    ): Pair<Int, Int> {
        val shortSide = res.shortSidePx
        val r = ratio.ratio ?: (9f / 16f)
        val rawW: Int
        val rawH: Int
        if (r < 1f) {
            rawW = shortSide
            rawH = (shortSide / r).roundToInt()
        } else {
            rawH = shortSide
            rawW = (shortSide * r).roundToInt()
        }
        // Align to multiples of 16 for hardware H.264 encoders
        val alignedW = (rawW / 16) * 16
        val alignedH = (rawH / 16) * 16
        return alignedW.coerceAtLeast(320) to alignedH.coerceAtLeast(320)
    }

    private fun buildComposition(
        project: MrcutProject,
        outW: Int,
        outH: Int,
    ): Composition {
        val editedClips = mutableListOf<EditedMediaItem>()
        var timelineCursorMs = 0L

        val layoutMode = if (project.blurBackground) {
            Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
        } else {
            Presentation.LAYOUT_SCALE_TO_FIT
        }

        project.clips.forEachIndexed { clipIdx, clip ->
            val clipStartOnTimeline = timelineCursorMs
            val clipEndOnTimeline = timelineCursorMs + clip.effectiveDurationMs
            timelineCursorMs = clipEndOnTimeline

            val mediaItem = MediaItem.Builder()
                .setUri(clip.uriString)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs)
                        .setEndPositionMs(clip.trimEndMs)
                        .build()
                )
                .build()

            val videoEffects = mutableListOf<Effect>()
            val audioProcessors = mutableListOf<AudioProcessor>()

            // 1. Scale / Rotate / Flip
            if (clip.rotationDegrees != 0 || clip.flipHorizontal) {
                videoEffects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setRotationDegrees((-clip.rotationDegrees).toFloat())
                        .setScale(if (clip.flipHorizontal) -1f else 1f, 1f)
                        .build()
                )
            }

            // 2. Target resolution & aspect ratio
            videoEffects.add(
                Presentation.createForWidthAndHeight(
                    outW,
                    outH,
                    layoutMode,
                )
            )

            // 3. Color Filter & Manual Adjustments
            addColorEffects(clip, videoEffects)

            // 4. Speed change (video + audio)
            if (abs(clip.speed - 1.0f) > 0.02f) {
                val speed = clip.speed.coerceIn(0.25f, 4.0f)
                val speedPair = Effects.createExperimentalSpeedChangingEffect(
                    object : SpeedProvider {
                        override fun getSpeed(timeUs: Long): Float = speed
                        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                    }
                )
                audioProcessors.add(speedPair.first)
                videoEffects.add(speedPair.second)
            }

            // 5. Text, Sticker, and Transition overlays active during this clip
            val overlays = buildOverlaysForClip(
                project = project,
                clipIndex = clipIdx,
                clip = clip,
                clipStartOnTimelineMs = clipStartOnTimeline,
                clipEndOnTimelineMs = clipEndOnTimeline,
                outW = outW,
            )
            if (overlays.isNotEmpty()) {
                videoEffects.add(OverlayEffect(overlays))
            }

            val editedItem = EditedMediaItem.Builder(mediaItem)
                .setRemoveAudio(clip.isMuted || clip.volume <= 0.01f)
                .setEffects(Effects(audioProcessors, videoEffects))
                .build()

            editedClips.add(editedItem)
        }

        val sequences = mutableListOf<EditedMediaItemSequence>()
        sequences.add(EditedMediaItemSequence.Builder(editedClips).build())

        val voiceDuckEndMs = if (project.autoDuckingEnabled && project.voiceoverTrack != null) {
            project.voiceoverTrack.startOnTimelineMs + project.voiceoverTrack.effectiveDurationMs
        } else {
            -1L
        }

        // Optional background music track (with Auto-Ducking when voiceover is present!)
        project.audioTrack?.let { audio ->
            val maxAudioEnd = (audio.trimStartMs + project.totalDurationMs)
                .coerceAtMost(audio.trimEndMs)
                .coerceAtLeast(audio.trimStartMs + 200L)
            val audioMediaItem = MediaItem.Builder()
                .setUri(audio.uriString)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(audio.trimStartMs)
                        .setEndPositionMs(maxAudioEnd)
                        .build()
                )
                .build()
            val bgmGain = GainAudioProcessor(
                baseGain = audio.volume.coerceIn(0f, 1.5f),
                duckStartMs = if (voiceDuckEndMs > 0L) (project.voiceoverTrack?.startOnTimelineMs ?: 0L) else -1L,
                duckEndMs = voiceDuckEndMs,
                duckFactor = 0.25f,
            )
            val editedAudio = EditedMediaItem.Builder(audioMediaItem)
                .setRemoveVideo(true)
                .setEffects(Effects(listOf(bgmGain), emptyList()))
                .build()
            sequences.add(EditedMediaItemSequence.Builder(listOf(editedAudio)).build())
        }

        // Independent Voiceover track (VieNeu AI / System TTS / Live Mic Recording)
        project.voiceoverTrack?.let { vo ->
            val maxVoEnd = (vo.trimStartMs + project.totalDurationMs)
                .coerceAtMost(vo.trimEndMs)
                .coerceAtLeast(vo.trimStartMs + 200L)
            val voMediaItem = MediaItem.Builder()
                .setUri(vo.uriString)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(vo.trimStartMs)
                        .setEndPositionMs(maxVoEnd)
                        .build()
                )
                .build()
            val voGain = GainAudioProcessor(baseGain = vo.volume.coerceIn(0f, 1.8f))
            val editedVo = EditedMediaItem.Builder(voMediaItem)
                .setRemoveVideo(true)
                .setEffects(Effects(listOf(voGain), emptyList()))
                .build()
            sequences.add(EditedMediaItemSequence.Builder(listOf(editedVo)).build())
        }

        return Composition.Builder(sequences).build()
    }

    private fun addColorEffects(clip: VideoClip, effects: MutableList<Effect>) {
        val intensity = clip.filterIntensity.coerceIn(0f, 1f)
        val preset = clip.filter

        if (preset.isGrayscale && intensity > 0.35f) {
            effects.add(RgbFilter.createGrayscaleFilter())
        } else {
            val r = (1f + (preset.rScale - 1f) * intensity).coerceIn(0.2f, 2f)
            val g = (1f + (preset.gScale - 1f) * intensity).coerceIn(0.2f, 2f)
            val b = (1f + (preset.bScale - 1f) * intensity).coerceIn(0.2f, 2f)
            if (abs(r - 1f) > 0.01f || abs(g - 1f) > 0.01f || abs(b - 1f) > 0.01f) {
                effects.add(
                    RgbAdjustment.Builder()
                        .setRedScale(r)
                        .setGreenScale(g)
                        .setBlueScale(b)
                        .build()
                )
            }
        }

        val totalContrast = (clip.contrast + preset.contrastBoost * intensity).coerceIn(-0.8f, 0.8f)
        if (abs(totalContrast) > 0.02f) {
            effects.add(Contrast(totalContrast))
        }

        val totalBrightness = (clip.brightness + preset.brightnessBoost * intensity).coerceIn(-0.6f, 0.6f)
        if (abs(totalBrightness) > 0.02f) {
            effects.add(Brightness(totalBrightness))
        }

        if (!preset.isGrayscale) {
            val totalSat = ((clip.saturation + preset.saturationBoost * intensity) * 100f).coerceIn(-100f, 100f)
            if (abs(totalSat) > 2f) {
                effects.add(HslAdjustment.Builder().adjustSaturation(totalSat).build())
            }
        }
    }

    private fun buildOverlaysForClip(
        project: MrcutProject,
        clipIndex: Int,
        clip: VideoClip,
        clipStartOnTimelineMs: Long,
        clipEndOnTimelineMs: Long,
        outW: Int,
    ): List<TextureOverlay> {
        val list = mutableListOf<TextureOverlay>()

        // Clip transitions (outgoing fade on this clip, incoming fade from previous clip)
        val clipDurUs = clip.effectiveDurationMs * 1000L
        if (clip.transitionOut == TransitionType.FADE_BLACK || clip.transitionOut == TransitionType.FLASH_WHITE) {
            val transColor = if (clip.transitionOut == TransitionType.FLASH_WHITE) Color.WHITE else Color.BLACK
            val durUs = (clip.transitionDurationMs.coerceIn(200L, 1200L) / 2L) * 1000L
            list.add(
                TimedTransitionOverlay(
                    colorInt = transColor,
                    isFadeIn = false,
                    clipDurationUs = clipDurUs,
                    transitionUs = durUs,
                )
            )
        }
        val prevClip = project.clips.getOrNull(clipIndex - 1)
        if (prevClip != null && (prevClip.transitionOut == TransitionType.FADE_BLACK || prevClip.transitionOut == TransitionType.FLASH_WHITE)) {
            val transColor = if (prevClip.transitionOut == TransitionType.FLASH_WHITE) Color.WHITE else Color.BLACK
            val durUs = (prevClip.transitionDurationMs.coerceIn(200L, 1200L) / 2L) * 1000L
            list.add(
                TimedTransitionOverlay(
                    colorInt = transColor,
                    isFadeIn = true,
                    clipDurationUs = clipDurUs,
                    transitionUs = durUs,
                )
            )
        }

        project.textOverlays.forEach { item ->
            if (item.text.isNotBlank() && item.endMs > clipStartOnTimelineMs && item.startMs < clipEndOnTimelineMs) {
                val ndcX = (item.xFraction * 2f - 1f).coerceIn(-0.92f, 0.92f)
                val ndcY = (1f - item.yFraction * 2f).coerceIn(-0.92f, 0.92f)
                val localStartUs = ((item.startMs - clipStartOnTimelineMs).coerceAtLeast(0L)) * 1000L
                val localEndUs = ((item.endMs - clipStartOnTimelineMs).coerceAtLeast(100L)) * 1000L
                if (item.karaokeEnabled) {
                    list.add(
                        KaraokeTextBitmapOverlay(
                            item = item,
                            outW = outW,
                            ndcX = ndcX,
                            ndcY = ndcY,
                            startUs = localStartUs,
                            endUs = localEndUs,
                        )
                    )
                } else {
                    val bmp = renderTextBitmap(item, outW, highlightWordIndex = -1)
                    list.add(TimedBitmapOverlay(bmp, ndcX, ndcY, localStartUs, localEndUs, item.animation))
                }
            }
        }

        // Image / Logo / Watermark overlays (PIP)
        project.imageOverlays.forEach { img ->
            if (img.endMs > clipStartOnTimelineMs && img.startMs < clipEndOnTimelineMs) {
                val bmp = loadOverlayImageBitmap(img.uriString, (outW * img.scale).roundToInt().coerceIn(64, outW))
                if (bmp != null) {
                    val ndcX = (img.xFraction * 2f - 1f).coerceIn(-0.95f, 0.95f)
                    val ndcY = (1f - img.yFraction * 2f).coerceIn(-0.95f, 0.95f)
                    val localStartUs = ((img.startMs - clipStartOnTimelineMs).coerceAtLeast(0L)) * 1000L
                    val localEndUs = ((img.endMs - clipStartOnTimelineMs).coerceAtLeast(100L)) * 1000L
                    list.add(
                        TimedBitmapOverlay(
                            bmp = bmp,
                            ndcX = ndcX,
                            ndcY = ndcY,
                            startUs = localStartUs,
                            endUs = localEndUs,
                            animation = TextAnimation.NONE,
                            baseAlpha = img.opacity.coerceIn(0.1f, 1f),
                        )
                    )
                }
            }
        }

        project.stickerOverlays.forEach { item ->
            if (item.endMs > clipStartOnTimelineMs && item.startMs < clipEndOnTimelineMs) {
                val bmp = renderStickerBitmap(item, outW)
                val ndcX = (item.xFraction * 2f - 1f).coerceIn(-0.92f, 0.92f)
                val ndcY = (1f - item.yFraction * 2f).coerceIn(-0.92f, 0.92f)
                val localStartUs = ((item.startMs - clipStartOnTimelineMs).coerceAtLeast(0L)) * 1000L
                val localEndUs = ((item.endMs - clipStartOnTimelineMs).coerceAtLeast(100L)) * 1000L
                list.add(TimedBitmapOverlay(bmp, ndcX, ndcY, localStartUs, localEndUs, TextAnimation.POP))
            }
        }

        return list
    }

    private fun loadOverlayImageBitmap(uriString: String, targetMaxPx: Int): Bitmap? = runCatching {
        val uri = Uri.parse(uriString)
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val maxSide = maxOf(raw.width, raw.height).coerceAtLeast(1)
        if (maxSide <= targetMaxPx) return raw
        val ratio = targetMaxPx.toFloat() / maxSide.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            raw,
            (raw.width * ratio).roundToInt().coerceAtLeast(1),
            (raw.height * ratio).roundToInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== raw) raw.recycle()
        scaled
    }.getOrNull()

    private fun typefaceFor(family: TextFontFamily): Typeface = when (family) {
        TextFontFamily.DEFAULT -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        TextFontFamily.SERIF -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
        TextFontFamily.MONOSPACE -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        TextFontFamily.CURSIVE -> Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
    }

    private fun renderTextBitmap(item: TextOverlayItem, outW: Int, highlightWordIndex: Int = -1): Bitmap {
        val scaleFactor = outW / 360f
        val textSizePx = (item.fontSizeSp * scaleFactor).coerceIn(26f, 140f)
        val baseColor = (item.customTextColor ?: item.style.textColor).toInt()
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textSizePx
            color = baseColor
            typeface = typefaceFor(item.fontFamily)
            textAlign = Paint.Align.CENTER
        }
        val padH = (22f * scaleFactor).roundToInt()
        val padV = (12f * scaleFactor).roundToInt()
        val maxTextW = (outW - padH * 2 - 24).coerceAtLeast(160)

        // Wrap explicit lines & long subtitle lines cleanly
        val wrappedLines = mutableListOf<String>()
        for (rawLine in item.text.split('\n')) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            if (textPaint.measureText(trimmed) <= maxTextW) {
                wrappedLines.add(trimmed)
            } else {
                val words = trimmed.split(Regex("\\s+"))
                val buf = StringBuilder()
                for (w in words) {
                    val candidate = if (buf.isEmpty()) w else "$buf $w"
                    if (buf.isNotEmpty() && textPaint.measureText(candidate) > maxTextW) {
                        wrappedLines.add(buf.toString())
                        buf.clear()
                        buf.append(w)
                    } else {
                        if (buf.isNotEmpty()) buf.append(' ')
                        buf.append(w)
                    }
                }
                if (buf.isNotEmpty()) wrappedLines.add(buf.toString())
            }
        }
        val lines = wrappedLines.ifEmpty { listOf(item.text) }

        val fm = textPaint.fontMetrics
        val lineHeight = (fm.descent - fm.ascent).roundToInt().coerceAtLeast(36)
        val lineGap = (6f * scaleFactor).roundToInt()
        val widest = lines.maxOf { textPaint.measureText(it).roundToInt() }.coerceAtLeast(60)

        val bmpW = (widest + padH * 2).coerceAtMost(outW - 12)
        val bmpH = lineHeight * lines.size + lineGap * (lines.size - 1) + padV * 2
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        item.style.backgroundColor?.let { bgCol ->
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = bgCol.toInt()
                style = Paint.Style.FILL
            }
            val r = 14f * scaleFactor
            canvas.drawRoundRect(RectF(2f, 2f, bmpW - 2f, bmpH - 2f), r, r, bgPaint)
        }

        val strokePaint = item.style.strokeColor?.let { strokeCol ->
            Paint(textPaint).apply {
                style = Paint.Style.STROKE
                strokeWidth = 6f * scaleFactor
                color = strokeCol.toInt()
                strokeJoin = Paint.Join.ROUND
            }
        }

        var globalWordIdx = 0
        lines.forEachIndexed { idx, line ->
            val baseline = padV + idx * (lineHeight + lineGap) - fm.ascent
            if (highlightWordIndex < 0) {
                if (strokePaint != null) {
                    canvas.drawText(line, bmpW / 2f, baseline, strokePaint)
                }
                canvas.drawText(line, bmpW / 2f, baseline, textPaint)
            } else {
                // Draw word-by-word with Karaoke highlight color on active word
                val words = line.split(' ')
                val totalLineW = textPaint.measureText(line)
                var cursorX = (bmpW - totalLineW) / 2f
                val spaceW = textPaint.measureText(" ")
                val leftPaint = Paint(textPaint).apply { textAlign = Paint.Align.LEFT }
                val leftStroke = strokePaint?.let { Paint(it).apply { textAlign = Paint.Align.LEFT } }
                for (w in words) {
                    val isActive = globalWordIdx == highlightWordIndex
                    leftPaint.color = if (isActive) item.highlightColorHex.toInt() else baseColor
                    if (leftStroke != null) canvas.drawText(w, cursorX, baseline, leftStroke)
                    canvas.drawText(w, cursorX, baseline, leftPaint)
                    cursorX += leftPaint.measureText(w) + spaceW
                    globalWordIdx++
                }
            }
        }
        return bmp
    }

    private inner class KaraokeTextBitmapOverlay(
        private val item: TextOverlayItem,
        private val outW: Int,
        private val ndcX: Float,
        private val ndcY: Float,
        private val startUs: Long,
        private val endUs: Long,
    ) : BitmapOverlay() {
        private val totalWords = item.text.trim().split(Regex("\\s+")).size.coerceAtLeast(1)
        private var lastWordIdx = -2
        private var cachedBmp: Bitmap = renderTextBitmap(item, outW, 0)

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val dur = (endUs - startUs).coerceAtLeast(100_000L)
            val prog = ((presentationTimeUs - startUs).toFloat() / dur.toFloat()).coerceIn(0f, 0.999f)
            val wordIdx = (prog * totalWords).toInt().coerceIn(0, totalWords - 1)
            if (wordIdx != lastWordIdx) {
                lastWordIdx = wordIdx
                cachedBmp = renderTextBitmap(item, outW, wordIdx)
            }
            return cachedBmp
        }

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
            val visible = presentationTimeUs in startUs..endUs
            return StaticOverlaySettings.Builder()
                .setOverlayFrameAnchor(0f, 0f)
                .setBackgroundFrameAnchor(ndcX, ndcY)
                .setAlphaScale(if (visible) 1f else 0f)
                .build()
        }
    }

    private fun renderStickerBitmap(item: StickerOverlayItem, outW: Int): Bitmap {
        val scaleFactor = outW / 360f
        val sizePx = (52f * item.scale * scaleFactor).roundToInt().coerceIn(48, 280)
        val bmp = Bitmap.createBitmap(sizePx + 24, sizePx + 24, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePx.toFloat()
            textAlign = Paint.Align.CENTER
        }
        val fm = paint.fontMetrics
        val baseline = bmp.height / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(item.emoji, bmp.width / 2f, baseline, paint)
        return bmp
    }

    private class TimedBitmapOverlay(
        private val bmp: Bitmap,
        private val ndcX: Float,
        private val ndcY: Float,
        private val startUs: Long,
        private val endUs: Long,
        private val animation: TextAnimation,
        private val baseAlpha: Float = 1f,
    ) : BitmapOverlay() {
        override fun getBitmap(presentationTimeUs: Long): Bitmap = bmp

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
            if (presentationTimeUs !in startUs..endUs) {
                return StaticOverlaySettings.Builder()
                    .setOverlayFrameAnchor(0f, 0f)
                    .setBackgroundFrameAnchor(ndcX, ndcY)
                    .setAlphaScale(0f)
                    .build()
            }
            val inProgress = ((presentationTimeUs - startUs).toFloat() / 280_000f).coerceIn(0f, 1f)
            val outProgress = ((endUs - presentationTimeUs).toFloat() / 200_000f).coerceIn(0f, 1f)

            var alpha = baseAlpha
            var scale = 1f
            var yPos = ndcY

            when (animation) {
                TextAnimation.NONE -> Unit
                TextAnimation.FADE -> {
                    alpha = minOf(inProgress, outProgress) * baseAlpha
                }
                TextAnimation.POP -> {
                    alpha = minOf(inProgress * 1.4f, outProgress).coerceIn(0f, 1f) * baseAlpha
                    scale = 0.65f + 0.35f * inProgress
                }
                TextAnimation.SLIDE_UP -> {
                    alpha = minOf(inProgress, outProgress) * baseAlpha
                    yPos = (ndcY - 0.10f * (1f - inProgress)).coerceIn(-0.95f, 0.95f)
                }
            }

            return StaticOverlaySettings.Builder()
                .setOverlayFrameAnchor(0f, 0f)
                .setBackgroundFrameAnchor(ndcX, yPos)
                .setScale(scale, scale)
                .setAlphaScale(alpha)
                .build()
        }
    }

    private class TimedTransitionOverlay(
        colorInt: Int,
        private val isFadeIn: Boolean,
        private val clipDurationUs: Long,
        private val transitionUs: Long,
    ) : BitmapOverlay() {
        private val solidBmp: Bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
            eraseColor(colorInt)
        }

        override fun getBitmap(presentationTimeUs: Long): Bitmap = solidBmp

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
            val alpha = if (isFadeIn) {
                if (presentationTimeUs in 0L..transitionUs) {
                    1f - (presentationTimeUs.toFloat() / transitionUs.coerceAtLeast(1L))
                } else 0f
            } else {
                val startFade = (clipDurationUs - transitionUs).coerceAtLeast(0L)
                if (presentationTimeUs >= startFade) {
                    ((presentationTimeUs - startFade).toFloat() / transitionUs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                } else 0f
            }
            return StaticOverlaySettings.Builder()
                .setOverlayFrameAnchor(0f, 0f)
                .setBackgroundFrameAnchor(0f, 0f)
                .setScale(300f, 300f)
                .setAlphaScale(alpha)
                .build()
        }
    }

    /**
     * Custom Media3 AudioProcessor applying volume gain + optional time-windowed Auto-Ducking.
     */
    private class GainAudioProcessor(
        private val baseGain: Float,
        private val duckStartMs: Long = -1L,
        private val duckEndMs: Long = -1L,
        private val duckFactor: Float = 0.25f,
    ) : BaseAudioProcessor() {
        private var framesProcessed = 0L

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
                return AudioProcessor.AudioFormat.NOT_SET
            }
            framesProcessed = 0L
            return inputAudioFormat
        }

        override fun onFlush() {
            framesProcessed = 0L
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining <= 0) return
            val out = replaceOutputBuffer(remaining)
            val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
            val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000)

            while (inputBuffer.remaining() >= 2 * channels) {
                val timeMs = (framesProcessed * 1000L) / sr
                val isDucked = duckEndMs > duckStartMs && timeMs in duckStartMs..duckEndMs
                val gain = if (isDucked) baseGain * duckFactor else baseGain
                for (c in 0 until channels) {
                    val sample = inputBuffer.short.toFloat() * gain
                    out.putShort(sample.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
                framesProcessed++
            }
            out.flip()
        }
    }

    private fun saveToGallery(sourceFile: File, fileName: String): Pair<Uri, String>? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Mrcut")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching null
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri to "Movies/Mrcut/$fileName"
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "Mrcut",
                ).apply { mkdirs() }
                val dest = File(dir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                Uri.fromFile(dest) to dest.absolutePath
            }
        }.getOrNull()
    }
}
