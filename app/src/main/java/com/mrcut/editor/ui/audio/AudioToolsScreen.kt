package com.mrcut.editor.ui.audio

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.mrcut.editor.engine.*
import com.mrcut.editor.ui.MrcutColors
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

enum class AudioStudioTab(val label: String) {
    VIDEO_TO_AUDIO("Video → Audio"),
    TRIM_MP3("Cắt MP3"),
    COMPRESS_MP3("Nén MP3"),
}

@Composable
fun AudioToolsScreen(
    initialTab: AudioStudioTab = AudioStudioTab.VIDEO_TO_AUDIO,
    hasNanoClone: Boolean,
    onBack: () -> Unit,
    onCloneVoiceUri: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { ProjectRepository(context) }

    var activeTab by remember { mutableStateOf(initialTab) }
    var sourceUri by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var sourceDurationMs by remember { mutableLongStateOf(0L) }
    var sourceSizeBytes by remember { mutableLongStateOf(0L) }
    var waveform by remember { mutableStateOf<List<Float>>(emptyList()) }

    var trimStartMs by remember { mutableLongStateOf(0L) }
    var trimEndMs by remember { mutableLongStateOf(0L) }
    var outputFormat by remember { mutableStateOf(AudioOutputFormat.MP3) }
    var qualityPreset by remember { mutableStateOf(AudioQualityPreset.CLONE_64K) }
    var normalizeForClone by remember { mutableStateOf(true) }

    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var progressLabel by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<AudioConvertResult?>(null) }

    // Preview player
    val player = remember { ExoPlayer.Builder(context).build() }
    var isPlaying by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }

    fun loadSelectedFile(uri: Uri) {
        player.stop()
        isPlaying = false
        result = null
        errorMsg = null
        sourceUri = uri
        scope.launch {
            val info = repo.inspectMedia(uri)
            val size = AudioConverterEngine.queryFileSize(context, uri)
            sourceName = info.displayName
            sourceDurationMs = info.durationMs.coerceAtLeast(500L)
            sourceSizeBytes = size
            trimStartMs = 0L
            trimEndMs = sourceDurationMs
            waveform = WaveformExtractor.extractBars(context, uri.toString(), 72)
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) loadSelectedFile(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MrcutColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(MrcutColors.Surface)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = {
                player.stop()
                onBack()
            }) {
                Icon(Icons.Rounded.ArrowBack, "Quay lại", tint = MrcutColors.TextPrimary)
            }
            Text(
                text = "Xưởng MP3 & Clone Giọng",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MrcutColors.TextPrimary,
            )
            Spacer(Modifier.width(48.dp))
        }

        // 3 Mode Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MrcutColors.Surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AudioStudioTab.entries.forEach { tab ->
                val sel = activeTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                        .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(10.dp))
                        .clickable {
                            activeTab = tab
                            if (tab == AudioStudioTab.COMPRESS_MP3) {
                                outputFormat = AudioOutputFormat.MP3
                                normalizeForClone = false
                            } else if (tab == AudioStudioTab.VIDEO_TO_AUDIO) {
                                normalizeForClone = true
                            }
                        }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary,
                        maxLines = 1,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // File Picker Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MrcutColors.SurfaceElevated)
                    .border(1.dp, if (sourceUri != null) MrcutColors.Primary.copy(alpha = 0.5f) else MrcutColors.Border, RoundedCornerShape(16.dp))
                    .clickable {
                        val mime = if (activeTab == AudioStudioTab.VIDEO_TO_AUDIO) arrayOf("video/*", "audio/*") else arrayOf("audio/*", "video/*")
                        mediaPicker.launch(mime)
                    }
                    .padding(16.dp),
            ) {
                if (sourceUri == null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(MrcutColors.PrimaryDim),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (activeTab == AudioStudioTab.VIDEO_TO_AUDIO) Icons.Rounded.VideoFile else Icons.Rounded.AudioFile,
                                contentDescription = null,
                                tint = MrcutColors.Primary,
                            )
                        }
                        Column {
                            Text(
                                text = when (activeTab) {
                                    AudioStudioTab.VIDEO_TO_AUDIO -> "Chọn Video cần tách âm thanh"
                                    AudioStudioTab.TRIM_MP3 -> "Chọn file MP3 / WAV / M4A để cắt"
                                    AudioStudioTab.COMPRESS_MP3 -> "Chọn file MP3 / Audio để nén nhẹ"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MrcutColors.TextPrimary,
                            )
                            Text(
                                text = "Hỗ trợ MP4, MOV, MKV, MP3, WAV, M4A",
                                style = MaterialTheme.typography.labelSmall,
                                color = MrcutColors.TextSecondary,
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = sourceName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MrcutColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "Thời lượng: ${TimelineEngine.formatTimecode(sourceDurationMs)} · ${formatSizeMb(sourceSizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MrcutColors.Primary,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(
                                onClick = {
                                    if (isPlaying) {
                                        player.pause()
                                        isPlaying = false
                                    } else {
                                        player.setMediaItem(MediaItem.fromUri(sourceUri!!))
                                        player.prepare()
                                        player.seekTo(trimStartMs)
                                        player.play()
                                        isPlaying = true
                                    }
                                },
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle,
                                    "Nghe thử",
                                    tint = MrcutColors.Primary,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                            TextButton(onClick = {
                                val mime = if (activeTab == AudioStudioTab.VIDEO_TO_AUDIO) arrayOf("video/*", "audio/*") else arrayOf("audio/*", "video/*")
                                mediaPicker.launch(mime)
                            }) {
                                Text("Đổi file", color = MrcutColors.TextSecondary)
                            }
                        }
                    }
                }
            }

            // Interactive Waveform + Precision Trim Range (available in all modes!)
            if (sourceUri != null && sourceDurationMs > 0L) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MrcutColors.Surface)
                        .border(1.dp, MrcutColors.Border, RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Cắt đoạn: ${TimelineEngine.formatTimecode(trimStartMs)} → ${TimelineEngine.formatTimecode(trimEndMs)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MrcutColors.TextPrimary,
                        )
                        val cutSec = ((trimEndMs - trimStartMs) / 1000.0)
                        Text(
                            text = String.format(Locale.US, "%.1fs", cutSec),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MrcutColors.Primary,
                        )
                    }

                    // Waveform preview with highlighted selected window
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0C0D14)),
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp)) {
                            val bars = waveform.ifEmpty { List(48) { 0.35f } }
                            val startFrac = trimStartMs.toFloat() / sourceDurationMs.coerceAtLeast(1L).toFloat()
                            val endFrac = trimEndMs.toFloat() / sourceDurationMs.coerceAtLeast(1L).toFloat()
                            val barW = (size.width / bars.size).coerceAtLeast(2f)
                            val midY = size.height / 2f
                            bars.forEachIndexed { idx, amp ->
                                val f = idx.toFloat() / bars.size
                                val inside = f in startFrac..endFrac
                                val h = (amp * midY).coerceAtLeast(3f)
                                val x = idx * barW + barW * 0.5f
                                drawLine(
                                    color = if (inside) MrcutColors.Primary else MrcutColors.BorderLight,
                                    start = Offset(x, midY - h),
                                    end = Offset(x, midY + h),
                                    strokeWidth = (barW * 0.6f).coerceIn(2f, 4.5f),
                                )
                            }
                        }
                    }

                    RangeSlider(
                        value = trimStartMs.toFloat()..trimEndMs.toFloat(),
                        onValueChange = { range ->
                            trimStartMs = range.start.toLong()
                            trimEndMs = range.endInclusive.toLong().coerceAtLeast(trimStartMs + 300L)
                        },
                        valueRange = 0f..sourceDurationMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = MrcutColors.Primary,
                            activeTrackColor = MrcutColors.Primary,
                        ),
                    )
                    if (activeTab != AudioStudioTab.COMPRESS_MP3) {
                        Text(
                            text = "Mẹo Clone giọng VieNeu: cắt 1 đoạn giọng nói rõ dài 5–15 giây sẽ cho chất lượng clone tốt nhất.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MrcutColors.TextMuted,
                        )
                    }
                }
            }

            // Output Format Selector (MP3 / WAV / M4A)
            if (activeTab != AudioStudioTab.COMPRESS_MP3) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Định dạng xuất", style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioOutputFormat.entries.forEach { fmt ->
                            val sel = outputFormat == fmt
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.SurfaceElevated)
                                    .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(12.dp))
                                    .clickable { outputFormat = fmt }
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = ".${fmt.label}",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary,
                                )
                            }
                        }
                    }
                }
            }

            // Bitrate & Compression Selector (for MP3 & M4A)
            if (outputFormat != AudioOutputFormat.WAV || activeTab == AudioStudioTab.COMPRESS_MP3) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (activeTab == AudioStudioTab.COMPRESS_MP3) "Mức nén MP3 (Bitrate)" else "Chất lượng / Bitrate",
                        style = MaterialTheme.typography.labelMedium,
                        color = MrcutColors.TextSecondary,
                    )
                    AudioQualityPreset.entries.forEach { preset ->
                        val sel = qualityPreset == preset
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.Surface)
                                .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(12.dp))
                                .clickable { qualityPreset = preset }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary,
                                )
                                Text(preset.detail, style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
                            }
                            if (sel) Icon(Icons.Rounded.CheckCircle, null, tint = MrcutColors.Primary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }

            // Voice Clone Prep Toggle
            if (activeTab != AudioStudioTab.COMPRESS_MP3) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (normalizeForClone) MrcutColors.PrimaryDim else MrcutColors.Surface)
                        .clickable { normalizeForClone = !normalizeForClone }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Chuẩn hóa Clone giọng (Mono · Lọc khoảng lặng)",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MrcutColors.TextPrimary,
                        )
                        Text(
                            text = "Tự cắt im lặng đầu/cuối & cân bằng âm lượng chuẩn VieNeu AI",
                            style = MaterialTheme.typography.labelSmall,
                            color = MrcutColors.TextSecondary,
                        )
                    }
                    Switch(
                        checked = normalizeForClone,
                        onCheckedChange = { normalizeForClone = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = MrcutColors.OnPrimary, checkedTrackColor = MrcutColors.Primary),
                    )
                }
            }

            // Progress or Error
            if (isProcessing) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MrcutColors.SurfaceElevated)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(progressLabel, style = MaterialTheme.typography.labelMedium, color = MrcutColors.Primary)
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(999.dp)),
                        color = MrcutColors.Primary,
                        trackColor = MrcutColors.SurfaceCard,
                    )
                }
            }

            errorMsg?.let { err ->
                Text(err, style = MaterialTheme.typography.labelMedium, color = MrcutColors.Error)
            }

            // Main Action CTA
            Button(
                onClick = {
                    val uri = sourceUri ?: return@Button
                    isProcessing = true
                    errorMsg = null
                    result = null
                    scope.launch {
                        runCatching {
                            val finalFmt = if (activeTab == AudioStudioTab.COMPRESS_MP3) AudioOutputFormat.MP3 else outputFormat
                            AudioConverterEngine.processAudio(
                                context = context,
                                sourceUri = uri,
                                baseName = sourceName,
                                format = finalFmt,
                                preset = qualityPreset,
                                trimStartMs = trimStartMs,
                                trimEndMs = trimEndMs,
                                normalizeForClone = normalizeForClone,
                                onProgress = { p, lbl -> progress = p; progressLabel = lbl },
                            )
                        }.onSuccess { res ->
                            result = res
                            isProcessing = false
                        }.onFailure { err ->
                            errorMsg = err.localizedMessage ?: "Xử lý âm thanh thất bại"
                            isProcessing = false
                        }
                    }
                },
                enabled = sourceUri != null && !isProcessing,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MrcutColors.Primary,
                    contentColor = MrcutColors.OnPrimary,
                ),
            ) {
                Icon(Icons.Rounded.GraphicEq, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when (activeTab) {
                        AudioStudioTab.VIDEO_TO_AUDIO -> "Đổi sang .${outputFormat.label} ngay"
                        AudioStudioTab.TRIM_MP3 -> "Cắt & Lưu .${outputFormat.label}"
                        AudioStudioTab.COMPRESS_MP3 -> "Nén MP3 (${qualityPreset.label})"
                    },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                )
            }

            // Result Card
            result?.let { res ->
                val savedPct = if (res.originalBytes > 0L) {
                    ((1.0 - res.outputBytes.toDouble() / res.originalBytes.toDouble()) * 100.0).roundToInt()
                } else 0

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MrcutColors.SurfaceElevated)
                        .border(1.dp, MrcutColors.Success.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = MrcutColors.Success)
                        Text("Xuất thành công!", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = MrcutColors.TextPrimary)
                    }
                    Text(
                        text = "${res.displayPath}\n${formatSizeMb(res.originalBytes)} → ${formatSizeMb(res.outputBytes)}" +
                            if (savedPct > 0) " (Giảm $savedPct%)" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = MrcutColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                player.setMediaItem(MediaItem.fromUri(res.outputUri))
                                player.prepare()
                                player.play()
                                isPlaying = true
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MrcutColors.Primary),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = MrcutColors.Primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Nghe thử", color = MrcutColors.Primary, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = res.format.mime
                                    putExtra(Intent.EXTRA_STREAM, res.outputUri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(Intent.createChooser(share, "Chia sẻ âm thanh Mrcut")) }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MrcutColors.BorderLight),
                        ) {
                            Icon(Icons.Rounded.Share, null, tint = MrcutColors.TextPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Chia sẻ", color = MrcutColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Button(
                        onClick = { onCloneVoiceUri(res.outputUri) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MrcutColors.Secondary,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(
                            text = if (hasNanoClone) "🧬 Dùng file này để Clone giọng VieNeu ngay" else "🧬 Gửi sang Clone giọng VieNeu",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

private fun formatSizeMb(bytes: Long): String {
    if (bytes <= 0L) return "—"
    return if (bytes < 1024 * 1024) {
        "${bytes / 1024} KB"
    } else {
        String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
