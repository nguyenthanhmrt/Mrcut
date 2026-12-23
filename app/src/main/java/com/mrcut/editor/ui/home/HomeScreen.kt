package com.mrcut.editor.ui.home

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mrcut.editor.engine.TimelineEngine
import com.mrcut.editor.model.EditorTool
import com.mrcut.editor.model.MrcutProject
import com.mrcut.editor.ui.MrcutColors
import com.mrcut.editor.ui.audio.AudioStudioTab
import com.mrcut.editor.ui.viewmodel.EditorUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    state: EditorUiState,
    onPickVideos: (EditorTool) -> Unit,
    onOpenAudioStudio: (AudioStudioTab) -> Unit,
    onCreateDemo: () -> Unit,
    onOpenProject: (MrcutProject) -> Unit,
    onRenameProject: (String, String) -> Unit,
    onDuplicateProject: (MrcutProject) -> Unit,
    onDeleteProject: (String) -> Unit,
) {
    var renamingProject by remember { mutableStateOf<MrcutProject?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MrcutColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top Brand Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(MrcutColors.Primary, Color(0xFF2563EB))
                            )
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCut,
                        contentDescription = "Mrcut",
                        tint = MrcutColors.OnPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = "Mrcut",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.5).sp,
                        ),
                        color = MrcutColors.TextPrimary,
                    )
                    Text(
                        text = "Trình chỉnh sửa video",
                        style = MaterialTheme.typography.labelSmall,
                        color = MrcutColors.TextSecondary,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MrcutColors.PrimaryDim,
                border = androidx.compose.foundation.BorderStroke(1.dp, MrcutColors.Primary.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = "STUDIO OFFLINE",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MrcutColors.Primary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Hero New Project CTA (CapCut signature card)
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF00E5FF), Color(0xFF0EA5E9), Color(0xFF2563EB))
                            )
                        )
                        .clickable { onPickVideos(EditorTool.NONE) }
                        .padding(vertical = 26.dp, horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF041318)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Dự án mới",
                                tint = MrcutColors.Primary,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Dự án mới",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                            color = Color(0xFF041318),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Chọn 1 hoặc nhiều video từ máy để cắt ghép, chèn chữ, lọc màu & xuất HD",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xCC041318),
                        )
                    }
                }
            }

            // Quick Tools Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    QuickActionTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.ContentCut,
                        label = "Cắt nhanh",
                        tint = MrcutColors.Primary,
                        onClick = { onPickVideos(EditorTool.EDIT) },
                    )
                    QuickActionTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.VideoLibrary,
                        label = "Ghép clip",
                        tint = Color(0xFF38BDF8),
                        onClick = { onPickVideos(EditorTool.NONE) },
                    )
                    QuickActionTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.MusicNote,
                        label = "Chèn nhạc",
                        tint = MrcutColors.Success,
                        onClick = { onPickVideos(EditorTool.AUDIO) },
                    )
                    QuickActionTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.AutoAwesome,
                        label = "Video mẫu",
                        tint = MrcutColors.Secondary,
                        onClick = onCreateDemo,
                    )
                }
            }

            // Audio & MP3 Studio Card (Video -> MP3/WAV/M4A, Trim MP3, Compress MP3)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MrcutColors.Surface)
                        .border(1.dp, MrcutColors.Border, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.GraphicEq, null, tint = MrcutColors.Primary, modifier = Modifier.size(20.dp))
                            Text(
                                text = "Xưởng MP3 & Clone Giọng",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MrcutColors.TextPrimary,
                            )
                        }
                        Text("MP3 · WAV · M4A", style = MaterialTheme.typography.labelSmall, color = MrcutColors.Primary)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioShortcutChip(
                            modifier = Modifier.weight(1f),
                            label = "Video → MP3",
                            onClick = { onOpenAudioStudio(AudioStudioTab.VIDEO_TO_AUDIO) },
                        )
                        AudioShortcutChip(
                            modifier = Modifier.weight(1f),
                            label = "✂️ Cắt MP3",
                            onClick = { onOpenAudioStudio(AudioStudioTab.TRIM_MP3) },
                        )
                        AudioShortcutChip(
                            modifier = Modifier.weight(1f),
                            label = "🗜️ Nén MP3",
                            onClick = { onOpenAudioStudio(AudioStudioTab.COMPRESS_MP3) },
                        )
                    }
                }
            }

            // Recent Projects Header
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Dự án (${state.projects.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MrcutColors.TextPrimary,
                    )
                    if (state.isBusy) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MrcutColors.Primary,
                            )
                            Text(
                                text = "Đang xử lý...",
                                style = MaterialTheme.typography.labelMedium,
                                color = MrcutColors.TextSecondary,
                            )
                        }
                    }
                }
            }

            if (state.projects.isEmpty()) {
                item {
                    EmptyProjectsCard(onCreateDemo = onCreateDemo)
                }
            } else {
                items(state.projects, key = { it.id }) { project ->
                    ProjectRowCard(
                        project = project,
                        thumbnail = state.coverThumbnails[project.id],
                        onClick = { onOpenProject(project) },
                        onRename = { renamingProject = project },
                        onDuplicate = { onDuplicateProject(project) },
                        onDelete = { onDeleteProject(project.id) },
                    )
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    renamingProject?.let { target ->
        RenameProjectDialog(
            currentName = target.name,
            onDismiss = { renamingProject = null },
            onConfirm = { newName ->
                onRenameProject(target.id, newName)
                renamingProject = null
            },
        )
    }
}

@Composable
private fun AudioShortcutChip(
    modifier: Modifier = Modifier,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MrcutColors.SurfaceElevated)
            .border(1.dp, MrcutColors.BorderLight, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = MrcutColors.TextPrimary,
            maxLines = 1,
        )
    }
}

@Composable
private fun QuickActionTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MrcutColors.SurfaceElevated)
            .border(1.dp, MrcutColors.Border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MrcutColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProjectRowCard(
    project: MrcutProject,
    thumbnail: Bitmap?,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val dateStr = remember(project.updatedAtMs) {
        SimpleDateFormat("dd/MM · HH:mm", Locale.getDefault()).format(Date(project.updatedAtMs))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MrcutColors.Surface)
            .border(1.dp, MrcutColors.Border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MrcutColors.SurfaceCard),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail.asImageBitmap(),
                    contentDescription = project.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Movie,
                    contentDescription = null,
                    tint = MrcutColors.TextMuted,
                    modifier = Modifier.size(26.dp),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xBB000000))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = TimelineEngine.formatShortDuration(project.totalDurationMs),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = Color.White,
                )
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = project.name,
                style = MaterialTheme.typography.titleMedium,
                color = MrcutColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${project.clips.size} clip · ${project.aspectRatio.label} · $dateStr",
                style = MaterialTheme.typography.labelMedium,
                color = MrcutColors.TextSecondary,
                maxLines = 1,
            )
            if (project.textOverlays.isNotEmpty() || project.audioTrack != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (project.textOverlays.isNotEmpty()) {
                        MiniBadge("T ${project.textOverlays.size}", MrcutColors.TrackText)
                    }
                    if (project.audioTrack != null) {
                        MiniBadge("Nhạc nền", MrcutColors.TrackAudio)
                    }
                }
            }
        }

        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Tùy chọn dự án",
                    tint = MrcutColors.TextSecondary,
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = MrcutColors.SurfaceElevated,
            ) {
                DropdownMenuItem(
                    text = { Text("Đổi tên", color = MrcutColors.TextPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = MrcutColors.TextSecondary) },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Nhân bản", color = MrcutColors.TextPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, null, tint = MrcutColors.TextSecondary) },
                    onClick = {
                        menuExpanded = false
                        onDuplicate()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Xóa dự án", color = MrcutColors.Error) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = MrcutColors.Error) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun MiniBadge(text: String, bg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg.copy(alpha = 0.25f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MrcutColors.TextPrimary,
        )
    }
}

@Composable
private fun EmptyProjectsCard(onCreateDemo: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MrcutColors.Surface)
            .border(1.dp, MrcutColors.Border, RoundedCornerShape(18.dp))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.VideoSettings,
            contentDescription = null,
            tint = MrcutColors.TextMuted,
            modifier = Modifier.size(44.dp),
        )
        Text(
            text = "Chưa có dự án nào",
            style = MaterialTheme.typography.titleMedium,
            color = MrcutColors.TextPrimary,
        )
        Text(
            text = "Bắt đầu bằng cách chọn video từ điện thoại hoặc dùng Video mẫu để trải nghiệm ngay.",
            style = MaterialTheme.typography.bodyMedium,
            color = MrcutColors.TextSecondary,
        )
        OutlinedButton(
            onClick = onCreateDemo,
            shape = RoundedCornerShape(999.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MrcutColors.Primary),
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = MrcutColors.Primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Thử ngay với Video mẫu", color = MrcutColors.Primary)
        }
    }
}

@Composable
private fun RenameProjectDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(currentName) { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MrcutColors.SurfaceElevated,
        title = { Text("Đổi tên dự án", color = MrcutColors.TextPrimary) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("Tên dự án") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MrcutColors.Primary,
                    unfocusedBorderColor = MrcutColors.BorderLight,
                    focusedTextColor = MrcutColors.TextPrimary,
                    unfocusedTextColor = MrcutColors.TextPrimary,
                ),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MrcutColors.Primary,
                    contentColor = MrcutColors.OnPrimary,
                ),
            ) {
                Text("Lưu")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy", color = MrcutColors.TextSecondary)
            }
        },
    )
}
