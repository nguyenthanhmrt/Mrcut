package com.mrcut.editor.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.mrcut.editor.model.MrcutProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Captures the exact video frame at [playheadMs], composites active text overlays,
 * and saves an HD JPEG thumbnail cover directly to Pictures/Mrcut/.
 */
object CoverExporter {

    suspend fun saveCoverAtPlayhead(
        context: Context,
        project: MrcutProject,
        playheadMs: Long,
    ): String? = withContext(Dispatchers.IO) {
        val loc = TimelineEngine.locatePlayhead(project, playheadMs) ?: return@withContext null
        val uri = Uri.parse(loc.clip.uriString)
        val retriever = MediaMetadataRetriever()
        val frame: Bitmap = try {
            if (uri.scheme == "file" && uri.path != null) retriever.setDataSource(uri.path)
            else retriever.setDataSource(context, uri)
            retriever.getFrameAtTime(loc.sourcePositionMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return@withContext null
        } catch (_: Throwable) {
            return@withContext null
        } finally {
            runCatching { retriever.release() }
        }

        val outBmp = frame.copy(Bitmap.Config.ARGB_8888, true)
        if (outBmp !== frame) frame.recycle()
        val canvas = Canvas(outBmp)
        val w = outBmp.width.toFloat()
        val h = outBmp.height.toFloat()

        // Draw active text overlays onto cover
        project.textOverlays
            .filter { playheadMs in it.startMs..it.endMs && it.text.isNotBlank() }
            .forEach { item ->
                val scale = w / 360f
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = (item.fontSizeSp * scale).coerceIn(28f, 150f)
                    color = (item.customTextColor ?: item.style.textColor).toInt()
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                val cx = w * item.xFraction
                val cy = h * item.yFraction
                val lines = item.text.split('\n')
                val fm = paint.fontMetrics
                val lh = fm.descent - fm.ascent
                val totalH = lh * lines.size
                val widest = lines.maxOf { paint.measureText(it) }
                item.style.backgroundColor?.let { bg ->
                    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg.toInt() }
                    val padH = 20f * scale
                    val padV = 12f * scale
                    canvas.drawRoundRect(
                        RectF(cx - widest / 2 - padH, cy - totalH / 2 - padV, cx + widest / 2 + padH, cy + totalH / 2 + padV),
                        14f * scale,
                        14f * scale,
                        bgPaint,
                    )
                }
                lines.forEachIndexed { i, line ->
                    val y = cy - totalH / 2 + i * lh - fm.ascent
                    canvas.drawText(line, cx, y, paint)
                }
            }

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "Mrcut_Cover_$stamp.jpg"
        val savedPath = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Mrcut")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val outUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
                resolver.openOutputStream(outUri)?.use { out ->
                    outBmp.compress(Bitmap.CompressFormat.JPEG, 94, out)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(outUri, values, null, null)
                "Pictures/Mrcut/$fileName"
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "Mrcut",
                ).apply { mkdirs() }
                val dest = File(dir, fileName)
                FileOutputStream(dest).use { out -> outBmp.compress(Bitmap.CompressFormat.JPEG, 94, out) }
                dest.absolutePath
            }
        }.getOrNull()
        outBmp.recycle()
        savedPath
    }
}
