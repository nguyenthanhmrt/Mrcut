package com.mrcut.editor.ui.export

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mrcut.editor.engine.TimelineEngine
import com.mrcut.editor.model.*
import com.mrcut.editor.ui.MrcutColors
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ExportDialog(
    project: MrcutProject,
    config: ExportConfig,
    exportState: ExportState,
    onConfigChange: (ExportConfig) -> Unit,
    onStartExport: () -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current

    Dialog(
        onDismissRequest = {
            if (exportState !is ExportState.Running) onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(24.dp))
                .border(1.dp, MrcutColors.Border, RoundedCornerShape(24.dp)),
            color = MrcutColors.SurfaceElevated,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (exportState) {
                    is ExportState.Idle -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Xuất video MP4",
                                style = MaterialTheme.typography.titleLarge,
                                color = MrcutColors.TextPrimary,
                            )
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Rounded.Close, "Đóng", tint = MrcutColors.TextSecondary)
                            }
                        }

                        // Project summary chip
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MrcutColors.Surface)
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            SummaryStat("Thời lượng", TimelineEngine.formatShortDuration(project.totalDurationMs))
                            SummaryStat("Tỷ lệ", project.aspectRatio.label)
                            SummaryStat("Số clip", "${project.clips.size}")
                        }

                        // Resolution selector
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Độ phân giải",
                                style = MaterialTheme.typography.labelMedium,
                                color = MrcutColors.TextSecondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ExportResolution.entries.forEach { res ->
                                    val selected = config.resolution == res
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (selected) MrcutColors.PrimaryDim else MrcutColors.Surface)
                                            .border(
                                                1.dp,
                                                if (selected) MrcutColors.Primary else MrcutColors.Border,
                                                RoundedCornerShape(12.dp),
                                            )
                                            .clickable { onConfigChange(config.copy(resolution = res)) }
                                            .padding(vertical = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = res.label,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (selected) MrcutColors.Primary else MrcutColors.TextPrimary,
                                        )
                                    }
                                }
                            }
                        }

                        // FPS selector
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Tốc độ khung hình (FPS)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MrcutColors.TextSecondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(24, 30, 60).forEach { fps ->
                                    val selected = config.fps == fps
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (selected) MrcutColors.PrimaryDim else MrcutColors.Surface)
                                            .border(
                                                1.dp,
                                                if (selected) MrcutColors.Primary else MrcutColors.Border,
                                                RoundedCornerShape(12.dp),
                                            )
                                            .clickable { onConfigChange(config.copy(fps = fps)) }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "$fps fps",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (selected) MrcutColors.Primary else MrcutColors.TextPrimary,
                                        )
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = onStartExport,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MrcutColors.Primary,
                                contentColor = MrcutColors.OnPrimary,
                            ),
                        ) {
                            Icon(Icons.Rounded.FileUpload, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Bắt đầu xuất", style = MaterialTheme.typography.titleMedium)
                        }
                    }

                    is ExportState.Running -> {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = "${(exportState.progress * 100).roundToInt()}%",
                                style = MaterialTheme.typography.displaySmall,
                                color = MrcutColors.Primary,
                            )
                            LinearProgressIndicator(
                                progress = { exportState.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = MrcutColors.Primary,
                                trackColor = MrcutColors.SurfaceCard,
                            )
                            Text(
                                text = exportState.statusText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MrcutColors.TextSecondary,
                            )
                            Text(
                                text = "Vui lòng giữ màn hình sáng trong lúc xuất...",
                                style = MaterialTheme.typography.labelMedium,
                                color = MrcutColors.TextMuted,
                            )
                            OutlinedButton(
                                onClick = onCancelExport,
                                shape = RoundedCornerShape(999.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MrcutColors.Error),
                            ) {
                                Text("Hủy xuất", color = MrcutColors.Error)
                            }
                        }
                    }

                    is ExportState.Success -> {
                        val sizeMb = exportState.sizeBytes / (1024.0 * 1024.0)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(MrcutColors.Success.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Thành công",
                                    tint = MrcutColors.Success,
                                    modifier = Modifier.size(36.dp),
                                )
                            }
                            Text(
                                text = "Xuất video thành công!",
                                style = MaterialTheme.typography.titleLarge,
                                color = MrcutColors.TextPrimary,
                            )
                            Text(
                                text = "${exportState.displayPath} (${String.format(Locale.US, "%.2f", sizeMb)} MB)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MrcutColors.TextSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val uri = Uri.parse(exportState.outputUri)
                                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(uri, "video/mp4")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching { context.startActivity(viewIntent) }
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, MrcutColors.Primary),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = MrcutColors.Primary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Xem", color = MrcutColors.Primary)
                                }
                                Button(
                                    onClick = {
                                        val uri = Uri.parse(exportState.outputUri)
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "video/mp4"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching {
                                            context.startActivity(Intent.createChooser(shareIntent, "Chia sẻ video Mrcut"))
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MrcutColors.Primary,
                                        contentColor = MrcutColors.OnPrimary,
                                    ),
                                ) {
                                    Icon(Icons.Rounded.Share, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Chia sẻ")
                                }
                            }
                            TextButton(onClick = onDismiss) {
                                Text("Quay lại trình sửa", color = MrcutColors.TextSecondary)
                            }
                        }
                    }

                    is ExportState.Error -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = "Lỗi",
                                tint = MrcutColors.Error,
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = "Xuất video thất bại",
                                style = MaterialTheme.typography.titleMedium,
                                color = MrcutColors.TextPrimary,
                            )
                            Text(
                                text = exportState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MrcutColors.TextSecondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TextButton(onClick = onDismiss) {
                                    Text("Đóng", color = MrcutColors.TextSecondary)
                                }
                                Button(
                                    onClick = onStartExport,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MrcutColors.Primary,
                                        contentColor = MrcutColors.OnPrimary,
                                    ),
                                ) {
                                    Text("Thử lại")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextMuted)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = MrcutColors.TextPrimary)
    }
}
