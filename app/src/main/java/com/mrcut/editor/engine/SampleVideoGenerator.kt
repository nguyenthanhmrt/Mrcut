package com.mrcut.editor.engine

import android.content.Context
import android.graphics.*
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates a real hardware-encoded 6-second 720x1280 30fps H.264 MP4 sample video offline
 * so users can immediately try all Mrcut CapCut-style features even before picking gallery clips.
 */
object SampleVideoGenerator {

    suspend fun generateOrGetSample(context: Context): Uri = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "samples").apply { mkdirs() }
        val outFile = File(dir, "mrcut_sample_studio.mp4")
        if (outFile.exists() && outFile.length() > 30_000L) {
            return@withContext Uri.fromFile(outFile)
        }

        val width = 720
        val height = 1280
        val fps = 30
        val durationSec = 6
        val totalFrames = fps * durationSec
        val bitRate = 2_800_000

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false
        val bufferInfo = MediaCodec.BufferInfo()

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            style = Paint.Style.FILL
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 84f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CCF8FAFC")
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF2E63")
            style = Paint.Style.FILL
        }

        fun drainEncoder(endOfStream: Boolean) {
            if (endOfStream) encoder.signalEndOfInputStream()
            while (true) {
                val outIndex = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIndex >= 0 -> {
                        val encodedData = encoder.getOutputBuffer(outIndex)
                        if (encodedData != null && bufferInfo.size > 0 && muxerStarted) {
                            if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                            }
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        }

        try {
            for (frame in 0 until totalFrames) {
                val progress = frame.toFloat() / totalFrames.toFloat()
                val angle = progress * 2f * PI.toFloat()

                val canvas = inputSurface.lockCanvas(null)
                try {
                    // Animated aurora gradient backdrop
                    val c1 = Color.HSVToColor(floatArrayOf((195f + progress * 120f) % 360f, 0.78f, 0.24f))
                    val c2 = Color.HSVToColor(floatArrayOf((250f + progress * 90f) % 360f, 0.85f, 0.14f))
                    bgPaint.shader = LinearGradient(
                        0f, 0f, width.toFloat(), height.toFloat(),
                        c1, c2, Shader.TileMode.CLAMP,
                    )
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

                    // Floating glowing orbs
                    val cx1 = width * 0.5f + cos(angle) * 210f
                    val cy1 = height * 0.34f + sin(angle * 2f) * 120f
                    orbPaint.shader = RadialGradient(
                        cx1, cy1, 260f,
                        Color.parseColor("#8800E5FF"), Color.TRANSPARENT, Shader.TileMode.CLAMP,
                    )
                    canvas.drawCircle(cx1, cy1, 260f, orbPaint)

                    val cx2 = width * 0.5f - cos(angle) * 200f
                    val cy2 = height * 0.65f + sin(angle) * 140f
                    orbPaint.shader = RadialGradient(
                        cx2, cy2, 240f,
                        Color.parseColor("#77FF2E63"), Color.TRANSPARENT, Shader.TileMode.CLAMP,
                    )
                    canvas.drawCircle(cx2, cy2, 240f, orbPaint)

                    // Animated equalizer bars
                    val barCount = 16
                    val barAreaW = width * 0.72f
                    val startX = (width - barAreaW) / 2f
                    val step = barAreaW / barCount
                    val baseY = height * 0.62f
                    for (b in 0 until barCount) {
                        val h = 36f + 110f * (0.5f + 0.5f * sin(angle * 3f + b * 0.65f))
                        val left = startX + b * step + 6f
                        val right = left + step - 12f
                        canvas.drawRoundRect(left, baseY - h, right, baseY, 10f, 10f, barPaint)
                    }

                    // Scene badge
                    val sceneNum = (frame / (fps * 2)) + 1
                    val badgeRect = RectF(width * 0.5f - 110f, height * 0.20f, width * 0.5f + 110f, height * 0.20f + 56f)
                    canvas.drawRoundRect(badgeRect, 28f, 28f, badgePaint)
                    canvas.drawText("CẢNH 0$sceneNum", width * 0.5f, height * 0.20f + 40f, subPaint)

                    // Center title
                    canvas.drawText("MRCUT", width * 0.5f, height * 0.44f, titlePaint)
                    canvas.drawText(
                        String.format("Video mẫu · %02d:%02d", frame / fps, (frame % fps) * 3),
                        width * 0.5f,
                        height * 0.49f,
                        subPaint,
                    )
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }
                drainEncoder(false)
            }
            drainEncoder(true)
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { inputSurface.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }

        Uri.fromFile(outFile)
    }
}
