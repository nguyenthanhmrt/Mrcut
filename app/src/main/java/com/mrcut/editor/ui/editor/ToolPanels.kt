package com.mrcut.editor.ui.editor

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mrcut.editor.engine.TimelineEngine
import com.mrcut.editor.model.*
import com.mrcut.editor.ui.MrcutColors
import com.mrcut.editor.ui.audio.AudioStudioTab
import com.mrcut.editor.ui.viewmodel.EditorUiState
import com.mrcut.editor.ui.viewmodel.EditorViewModel
import com.mrcut.editor.voice.BuiltInSfx
import kotlin.math.roundToInt

private val TEXT_COLOR_SWATCHES = listOf(
    0xFFFFFFFFL, 0xFFFACC15L, 0xFF00E5FFL, 0xFFFF2E63L,
    0xFF10B981L, 0xFFF97316L, 0xFFEF4444L, 0xFF0A0A0DL,
)

private val STICKER_CATALOG = listOf(
    "🔥", "✨", "❤️", "😂", "🎬", "⚡", "💯", "🎵", "⭐", "👑",
    "💥", "🎉", "👀", "🚀", "💬", "🏷️", "🌈", "😎", "🥳", "🎥",
)

@Composable
fun BottomToolDock(
    activeTool: EditorTool,
    onSelectTool: (EditorTool) -> Unit,
) {
    val tools = listOf(
        EditorTool.EDIT to Icons.Rounded.ContentCut,
        EditorTool.AUDIO to Icons.Rounded.MusicNote,
        EditorTool.VOICE to Icons.Rounded.RecordVoiceOver,
        EditorTool.SUBTITLE to Icons.Rounded.Subtitles,
        EditorTool.TEXT to Icons.Rounded.TextFields,
        EditorTool.OVERLAY to Icons.Rounded.Layers,
        EditorTool.STICKER to Icons.Rounded.EmojiEmotions,
        EditorTool.FILTER to Icons.Rounded.AutoFixHigh,
        EditorTool.ADJUST to Icons.Rounded.Tune,
        EditorTool.RATIO to Icons.Rounded.AspectRatio,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MrcutColors.Surface)
            .border(width = 0.5.dp, color = MrcutColors.Border)
            .navigationBarsPadding()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tools.forEach { (tool, icon) ->
            val selected = activeTool == tool
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) MrcutColors.PrimaryDim else Color.Transparent)
                    .clickable { onSelectTool(tool) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = tool.label,
                    tint = if (selected) MrcutColors.Primary else MrcutColors.TextPrimary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = tool.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (selected) MrcutColors.Primary else MrcutColors.TextSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun ActiveToolPanel(
    state: EditorUiState,
    viewModel: EditorViewModel,
    onPickAudio: () -> Unit,
    onPickImageOverlay: () -> Unit,
    onPickCloneAudio: () -> Unit,
    onOpenAudioStudio: (AudioStudioTab) -> Unit,
    onPickSrtFile: () -> Unit,
    onExportSrtFile: () -> Unit,
    onStartLiveRecording: () -> Unit,
    onStartSpeechDictation: ((String) -> Unit) -> Unit,
) {
    val project = state.activeProject ?: return
    val selectedClip = project.clips.firstOrNull { it.id == state.selectedClipId }
        ?: TimelineEngine.locatePlayhead(project, state.playheadMs)?.clip
        ?: project.clips.firstOrNull()

    if (state.activeTool == EditorTool.NONE) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
            )
            .background(MrcutColors.SurfaceElevated)
            .border(width = 0.5.dp, color = MrcutColors.Border)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Panel header with close checkmark
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = state.activeTool.label,
                style = MaterialTheme.typography.titleMedium,
                color = MrcutColors.TextPrimary,
            )
            IconButton(
                onClick = { viewModel.setActiveTool(EditorTool.NONE) },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(Icons.Rounded.Check, "Xong", tint = MrcutColors.Primary, modifier = Modifier.size(20.dp))
            }
        }

        when (state.activeTool) {
            EditorTool.EDIT -> selectedClip?.let { EditClipPanel(it, viewModel) }
            EditorTool.AUDIO -> AudioPanel(project, onPickAudio, onStartLiveRecording, viewModel)
            EditorTool.VOICE -> VoiceAiPanel(state, viewModel, onPickCloneAudio, onOpenAudioStudio, onStartSpeechDictation)
            EditorTool.SUBTITLE -> SubtitleTranslatePanel(state, viewModel, onPickSrtFile, onExportSrtFile, onStartSpeechDictation)
            EditorTool.TEXT -> TextPanel(project, state.selectedTextId, viewModel)
            EditorTool.OVERLAY -> ImageOverlayPanel(project, state.selectedImageId, onPickImageOverlay, viewModel)
            EditorTool.STICKER -> StickerPanel(project, state.selectedStickerId, viewModel)
            EditorTool.FILTER -> selectedClip?.let { FilterPanel(it, viewModel) }
            EditorTool.ADJUST -> selectedClip?.let { AdjustPanel(it, viewModel) }
            EditorTool.RATIO -> RatioPanel(project, viewModel)
            EditorTool.NONE -> Unit
        }
    }
}

@Composable
private fun EditClipPanel(clip: VideoClip, viewModel: EditorViewModel) {
    var subMode by remember { mutableStateOf("actions") } // actions | trim | speed | volume

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ToolChip(Icons.Rounded.ContentCut, "Tách", highlighted = false) { viewModel.splitAtPlayhead() }
        ToolChip(Icons.Rounded.Straighten, "Cắt ngắn", highlighted = subMode == "trim") {
            subMode = if (subMode == "trim") "actions" else "trim"
        }
        ToolChip(Icons.Rounded.Speed, "Tốc độ ${clip.speed}x", highlighted = subMode == "speed") {
            subMode = if (subMode == "speed") "actions" else "speed"
        }
        ToolChip(
            if (clip.isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
            "Âm lượng",
            highlighted = subMode == "volume",
        ) {
            subMode = if (subMode == "volume") "actions" else "volume"
        }
        ToolChip(Icons.Rounded.RotateRight, "Xoay ${clip.rotationDegrees}°") { viewModel.rotateSelectedClip() }
        ToolChip(Icons.Rounded.Flip, "Lật") { viewModel.flipSelectedClip() }
        ToolChip(Icons.Rounded.ContentCopy, "Nhân bản") { viewModel.duplicateSelectedClip() }
        ToolChip(Icons.Rounded.ArrowBack, "Sang trái") { viewModel.moveSelectedClip(-1) }
        ToolChip(Icons.Rounded.ArrowForward, "Sang phải") { viewModel.moveSelectedClip(1) }
        ToolChip(Icons.Rounded.DeleteOutline, "Xóa", danger = true) { viewModel.deleteSelectedClip() }
    }

    when (subMode) {
        "trim" -> {
            val maxDur = clip.sourceDurationMs.coerceAtLeast(300L).toFloat()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Đầu: ${TimelineEngine.formatTimecode(clip.trimStartMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MrcutColors.TextSecondary,
                    )
                    Text(
                        "Cuối: ${TimelineEngine.formatTimecode(clip.trimEndMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MrcutColors.TextSecondary,
                    )
                }
                RangeSlider(
                    value = clip.trimStartMs.toFloat()..clip.trimEndMs.toFloat(),
                    onValueChange = { range ->
                        viewModel.trimSelectedClip(range.start.toLong(), range.endInclusive.toLong())
                    },
                    valueRange = 0f..maxDur,
                    colors = SliderDefaults.colors(
                        thumbColor = MrcutColors.Primary,
                        activeTrackColor = MrcutColors.Primary,
                    ),
                )
            }
        }

        "speed" -> {
            val presets = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(presets) { spd ->
                    val selected = kotlin.math.abs(clip.speed - spd) < 0.05f
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) MrcutColors.Primary else MrcutColors.SurfaceCard)
                            .clickable { viewModel.setSelectedClipSpeed(spd) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "${spd}x",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (selected) MrcutColors.OnPrimary else MrcutColors.TextPrimary,
                        )
                    }
                }
            }
        }

        "volume" -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IconButton(onClick = { viewModel.toggleSelectedClipMute() }) {
                    Icon(
                        imageVector = if (clip.isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        contentDescription = "Tắt/Bật tiếng",
                        tint = if (clip.isMuted) MrcutColors.Secondary else MrcutColors.Primary,
                    )
                }
                Slider(
                    value = if (clip.isMuted) 0f else clip.volume,
                    onValueChange = { viewModel.setSelectedClipVolume(it) },
                    valueRange = 0f..2f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = MrcutColors.Primary,
                        activeTrackColor = MrcutColors.Primary,
                    ),
                )
                Text(
                    text = "${((if (clip.isMuted) 0f else clip.volume) * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MrcutColors.TextPrimary,
                )
            }
        }
    }
}

@Composable
private fun AudioPanel(
    project: MrcutProject,
    onPickAudio: () -> Unit,
    onStartLiveRecording: () -> Unit,
    viewModel: EditorViewModel,
) {
    val isRecording by viewModel.isRecordingVoice.collectAsStateWithLifecycle()
    val amp by viewModel.recordingAmplitude.collectAsStateWithLifecycle()
    val recMs by viewModel.recordingElapsedMs.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 250.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Action row: Pick BGM + Live Mic Record
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPickAudio,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MrcutColors.SurfaceCard,
                    contentColor = MrcutColors.TextPrimary,
                ),
            ) {
                Icon(Icons.Rounded.LibraryMusic, null, tint = MrcutColors.TrackAudio, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (project.audioTrack == null) "Thêm nhạc nền" else "Đổi nhạc", style = MaterialTheme.typography.labelMedium)
            }

            Button(
                onClick = {
                    if (isRecording) viewModel.stopVoiceRecording() else onStartLiveRecording()
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRecording) MrcutColors.Error else MrcutColors.Secondary,
                    contentColor = Color.White,
                ),
            ) {
                Icon(
                    if (isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (isRecording) "Dừng (${TimelineEngine.formatShortDuration(recMs)})" else "Thu âm trực tiếp",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
        }

        if (isRecording) {
            LinearProgressIndicator(
                progress = { amp.coerceIn(0.05f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                color = MrcutColors.Secondary,
                trackColor = MrcutColors.SurfaceCard,
            )
        }

        // BGM Track Controls
        project.audioTrack?.let { bgm ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MrcutColors.Surface)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "🎵 ${bgm.displayName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MrcutColors.TrackAudio,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.removeAudioTrack() }) {
                        Text("Xóa", color = MrcutColors.Error, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nhạc nền", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
                    Slider(
                        value = bgm.volume,
                        onValueChange = { viewModel.updateAudioVolume(it) },
                        valueRange = 0f..1.5f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = MrcutColors.TrackAudio, activeTrackColor = MrcutColors.TrackAudio),
                    )
                    Text("${(bgm.volume * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextPrimary)
                }
            }
        }

        // Voiceover Track Controls
        project.voiceoverTrack?.let { vo ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MrcutColors.Surface)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "🎙️ ${vo.displayName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MrcutColors.Secondary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.removeVoiceoverTrack() }) {
                        Text("Xóa", color = MrcutColors.Error, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Giọng nói", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
                    Slider(
                        value = vo.volume,
                        onValueChange = { viewModel.updateVoiceoverVolume(it) },
                        valueRange = 0f..1.8f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = MrcutColors.Secondary, activeTrackColor = MrcutColors.Secondary),
                    )
                    Text("${(vo.volume * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextPrimary)
                }
            }
        }

        // Auto-Ducking Toggle
        if (project.audioTrack != null && project.voiceoverTrack != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (project.autoDuckingEnabled) MrcutColors.PrimaryDim else MrcutColors.Surface)
                    .clickable { viewModel.toggleAutoDucking() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-Ducking (Tự hạ nhạc nền)", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = MrcutColors.TextPrimary)
                    Text("Giảm nhạc xuống 25% khi giọng AI/Thu âm phát", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
                }
                Switch(
                    checked = project.autoDuckingEnabled,
                    onCheckedChange = { viewModel.toggleAutoDucking() },
                    colors = SwitchDefaults.colors(checkedThumbColor = MrcutColors.OnPrimary, checkedTrackColor = MrcutColors.Primary),
                )
            }
        }

        // Built-in DSP SFX Library (zero APK bloat)
        Text("Hiệu ứng âm thanh (SFX) tại đầu phát:", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(BuiltInSfx.entries) { sfx ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MrcutColors.SurfaceCard)
                        .border(1.dp, MrcutColors.Border, RoundedCornerShape(10.dp))
                        .clickable { viewModel.insertBuiltInSfx(sfx) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text("${sfx.emoji} ${sfx.label}", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextPrimary)
                }
            }
        }
    }
}

@Composable
private fun TextPanel(
    project: MrcutProject,
    selectedTextId: String?,
    viewModel: EditorViewModel,
) {
    val selected = project.textOverlays.firstOrNull { it.id == selectedTextId }
    var draftText by remember { mutableStateOf("") }
    var draftStyle by remember { mutableStateOf(TextStylePreset.CLASSIC_OUTLINE) }

    if (selected == null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draftText,
                onValueChange = { draftText = it },
                placeholder = { Text("Nhập nội dung chữ...", color = MrcutColors.TextMuted) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MrcutColors.Primary,
                    unfocusedBorderColor = MrcutColors.BorderLight,
                    focusedTextColor = MrcutColors.TextPrimary,
                    unfocusedTextColor = MrcutColors.TextPrimary,
                ),
            )
            Button(
                onClick = {
                    if (draftText.isNotBlank()) {
                        viewModel.addTextOverlay(draftText, draftStyle)
                        draftText = ""
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MrcutColors.Primary,
                    contentColor = MrcutColors.OnPrimary,
                ),
            ) {
                Text("Thêm")
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(TextStylePreset.entries) { style ->
                val isSel = style == draftStyle
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                        .border(1.dp, if (isSel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(10.dp))
                        .clickable { draftStyle = style }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(style.label, style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextPrimary)
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = selected.text,
                    onValueChange = { v -> viewModel.updateTextOverlay(selected.id) { it.copy(text = v) } },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MrcutColors.Primary,
                        unfocusedBorderColor = MrcutColors.BorderLight,
                        focusedTextColor = MrcutColors.TextPrimary,
                        unfocusedTextColor = MrcutColors.TextPrimary,
                    ),
                )
                IconButton(onClick = { viewModel.deleteTextOverlay(selected.id) }) {
                    Icon(Icons.Rounded.DeleteOutline, "Xóa chữ", tint = MrcutColors.Error)
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TextStylePreset.entries) { style ->
                    val isSel = style == selected.style
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                            .border(1.dp, if (isSel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(10.dp))
                            .clickable { viewModel.updateTextOverlay(selected.id) { it.copy(style = style) } }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(style.label, style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextPrimary)
                    }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TextAnimation.entries) { anim ->
                    val isSel = anim == selected.animation
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSel) MrcutColors.Secondary.copy(alpha = 0.22f) else MrcutColors.SurfaceCard)
                            .border(1.dp, if (isSel) MrcutColors.Secondary else MrcutColors.Border, RoundedCornerShape(10.dp))
                            .clickable { viewModel.updateTextOverlay(selected.id) { it.copy(animation = anim) } }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("✨ ${anim.label}", style = MaterialTheme.typography.labelMedium, color = if (isSel) MrcutColors.Secondary else MrcutColors.TextPrimary)
                    }
                }
            }
            // Font Family + Karaoke toggle
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(TextFontFamily.entries) { font ->
                    val isSel = font == selected.fontFamily
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                            .border(1.dp, if (isSel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(8.dp))
                            .clickable { viewModel.updateTextOverlay(selected.id) { it.copy(fontFamily = font) } }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(font.label, style = MaterialTheme.typography.labelSmall, color = if (isSel) MrcutColors.Primary else MrcutColors.TextPrimary)
                    }
                }
                item {
                    val kOn = selected.karaokeEnabled
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (kOn) MrcutColors.Warning.copy(alpha = 0.24f) else MrcutColors.SurfaceCard)
                            .border(1.dp, if (kOn) MrcutColors.Warning else MrcutColors.Border, RoundedCornerShape(8.dp))
                            .clickable { viewModel.updateTextOverlay(selected.id) { it.copy(karaokeEnabled = !it.karaokeEnabled) } }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(if (kOn) "🎤 Karaoke ✓" else "🎤 Karaoke", style = MaterialTheme.typography.labelSmall, color = if (kOn) MrcutColors.Warning else MrcutColors.TextSecondary)
                    }
                }
            }
            // Custom Text Color Swatches
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TEXT_COLOR_SWATCHES) { hex ->
                    val isSel = (selected.customTextColor ?: selected.style.textColor) == hex
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(hex))
                            .border(
                                width = if (isSel) 2.5.dp else 1.dp,
                                color = if (isSel) MrcutColors.Primary else MrcutColors.BorderLight,
                                shape = RoundedCornerShape(999.dp),
                            )
                            .clickable { viewModel.updateTextOverlay(selected.id) { it.copy(customTextColor = hex) } },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cỡ chữ", style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextSecondary)
                Slider(
                    value = selected.fontSizeSp,
                    onValueChange = { sz -> viewModel.updateTextOverlay(selected.id) { it.copy(fontSizeSp = sz) } },
                    valueRange = 16f..48f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = MrcutColors.Primary, activeTrackColor = MrcutColors.Primary),
                )
                Text("${selected.fontSizeSp.roundToInt()}", style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextPrimary)
            }
            Text(
                text = "Mẹo: Kéo chữ trực tiếp trên khung video để đổi vị trí",
                style = MaterialTheme.typography.labelSmall,
                color = MrcutColors.TextMuted,
            )
        }
    }
}

@Composable
private fun ImageOverlayPanel(
    project: MrcutProject,
    selectedImageId: String?,
    onPickImageOverlay: () -> Unit,
    viewModel: EditorViewModel,
) {
    val selected = project.imageOverlays.firstOrNull { it.id == selectedImageId }
        ?: project.imageOverlays.lastOrNull()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onPickImageOverlay,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MrcutColors.Primary,
                contentColor = MrcutColors.OnPrimary,
            ),
        ) {
            Icon(Icons.Rounded.AddPhotoAlternate, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Chèn Ảnh / Logo / Watermark (PNG, JPG)")
        }

        if (selected != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cỡ ảnh", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary, modifier = Modifier.width(50.dp))
                Slider(
                    value = selected.scale,
                    onValueChange = { sc -> viewModel.updateImageOverlay(selected.id) { it.copy(scale = sc) } },
                    valueRange = 0.15f..0.95f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = MrcutColors.Primary, activeTrackColor = MrcutColors.Primary),
                )
                Text("${(selected.scale * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextPrimary)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Độ mờ", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary, modifier = Modifier.width(50.dp))
                Slider(
                    value = selected.opacity,
                    onValueChange = { op -> viewModel.updateImageOverlay(selected.id) { it.copy(opacity = op) } },
                    valueRange = 0.15f..1.0f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = MrcutColors.Primary, activeTrackColor = MrcutColors.Primary),
                )
                IconButton(onClick = { viewModel.deleteImageOverlay(selected.id) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, "Xóa ảnh phủ", tint = MrcutColors.Error, modifier = Modifier.size(18.dp))
                }
            }
            Text("Mẹo: Kéo ảnh trực tiếp trên khung video để đặt vị trí logo", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextMuted)
        }
    }
}

@Composable
private fun StickerPanel(
    project: MrcutProject,
    selectedStickerId: String?,
    viewModel: EditorViewModel,
) {
    val selected = project.stickerOverlays.firstOrNull { it.id == selectedStickerId }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(STICKER_CATALOG) { emoji ->
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MrcutColors.SurfaceCard)
                    .clickable { viewModel.addStickerOverlay(emoji) },
                contentAlignment = Alignment.Center,
            ) {
                Text(emoji, fontSize = 24.sp)
            }
        }
    }
    if (selected != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Kích thước ${selected.emoji}", style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextSecondary)
            Slider(
                value = selected.scale,
                onValueChange = { sc -> viewModel.updateStickerOverlay(selected.id) { it.copy(scale = sc) } },
                valueRange = 0.5f..2.2f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = MrcutColors.Warning, activeTrackColor = MrcutColors.Warning),
            )
            IconButton(onClick = { viewModel.deleteStickerOverlay(selected.id) }) {
                Icon(Icons.Rounded.DeleteOutline, "Xóa nhãn dán", tint = MrcutColors.Error)
            }
        }
    }
}

@Composable
private fun FilterPanel(clip: VideoClip, viewModel: EditorViewModel) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(FilterPreset.entries) { preset ->
            val selected = clip.filter == preset
            Column(
                modifier = Modifier
                    .width(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                    .border(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) MrcutColors.Primary else MrcutColors.Border,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .clickable { viewModel.setSelectedClipFilter(preset) }
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            Color(
                                red = (0.45f * preset.rScale).coerceIn(0f, 1f),
                                green = (0.55f * preset.gScale).coerceIn(0f, 1f),
                                blue = (0.70f * preset.bScale).coerceIn(0f, 1f),
                            )
                        ),
                )
                Text(
                    text = preset.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) MrcutColors.Primary else MrcutColors.TextPrimary,
                    maxLines = 1,
                )
            }
        }
    }
    if (clip.filter != FilterPreset.NONE) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cường độ", style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextSecondary)
            Slider(
                value = clip.filterIntensity,
                onValueChange = { viewModel.setSelectedClipFilterIntensity(it) },
                valueRange = 0f..1f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = MrcutColors.Primary, activeTrackColor = MrcutColors.Primary),
            )
            Text("${(clip.filterIntensity * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextPrimary)
        }
    }
}

@Composable
private fun AdjustPanel(clip: VideoClip, viewModel: EditorViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AdjustSliderRow("Độ sáng", clip.brightness, -0.5f..0.5f) {
            viewModel.setSelectedClipAdjustments(brightness = it)
        }
        AdjustSliderRow("Tương phản", clip.contrast, -0.5f..0.5f) {
            viewModel.setSelectedClipAdjustments(contrast = it)
        }
        AdjustSliderRow("Độ bão hòa", clip.saturation, -1.0f..1.0f) {
            viewModel.setSelectedClipAdjustments(saturation = it)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { viewModel.resetSelectedClipAdjustments() }) {
                Text("Đặt lại màu", color = MrcutColors.Primary)
            }
        }
    }
}

@Composable
private fun AdjustSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MrcutColors.TextSecondary,
            modifier = Modifier.width(74.dp),
        )
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = MrcutColors.Primary, activeTrackColor = MrcutColors.Primary),
        )
        Text(
            text = "${(value * 100).roundToInt()}",
            style = MaterialTheme.typography.labelMedium,
            color = MrcutColors.TextPrimary,
            modifier = Modifier.width(34.dp),
        )
    }
}

@Composable
private fun RatioPanel(project: MrcutProject, viewModel: EditorViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AspectRatioPreset.entries.forEach { preset ->
                val selected = preset == project.aspectRatio
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MrcutColors.Primary else MrcutColors.Border,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable { viewModel.setAspectRatio(preset) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (selected) MrcutColors.Primary else MrcutColors.TextPrimary,
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (project.blurBackground) MrcutColors.PrimaryDim else MrcutColors.Surface)
                .clickable { viewModel.toggleBlurBackground() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Tràn viền / Làm mờ nền", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = MrcutColors.TextPrimary)
                Text("Lấp đầy khung tỷ lệ 9:16 không còn 2 vạch đen", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
            }
            Switch(
                checked = project.blurBackground,
                onCheckedChange = { viewModel.toggleBlurBackground() },
                colors = SwitchDefaults.colors(checkedThumbColor = MrcutColors.OnPrimary, checkedTrackColor = MrcutColors.Primary),
            )
        }
    }
}

@Composable
private fun ToolChip(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val fg = when {
        danger -> MrcutColors.Error
        highlighted -> MrcutColors.Primary
        else -> MrcutColors.TextPrimary
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (highlighted) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
            .border(
                1.dp,
                if (highlighted) MrcutColors.Primary else MrcutColors.Border,
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, label, tint = fg, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
    }
}
