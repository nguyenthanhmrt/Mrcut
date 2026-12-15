package com.mrcut.editor.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mrcut.editor.engine.TimelineEngine
import com.mrcut.editor.model.*
import com.mrcut.editor.ui.MrcutColors
import kotlin.math.roundToInt

@Composable
fun MultiTrackTimeline(
    project: MrcutProject,
    playheadMs: Long,
    selectedClipId: String?,
    selectedTextId: String?,
    selectedStickerId: String?,
    zoomPxPerSec: Float,
    clipFilmstrips: Map<String, List<Bitmap>>,
    bgmWaveform: List<Float>,
    voiceoverWaveform: List<Float>,
    onSeekMs: (Long) -> Unit,
    onSelectClip: (String) -> Unit,
    onDirectTrimClip: (String, Long, Long) -> Unit,
    onSelectText: (String) -> Unit,
    onSelectSticker: (String) -> Unit,
    onAddClipClick: () -> Unit,
    onAddAudioClick: () -> Unit,
    onVoiceoverClick: () -> Unit,
    onSetTransition: (String, TransitionType) -> Unit,
    onZoomChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val totalMs = project.totalDurationMs.coerceAtLeast(1000L)
    val dpPerSec: Dp = with(density) { zoomPxPerSec.dp }
    val scrollState = rememberScrollState()

    // 120Hz smooth pixel-by-pixel scroll sync (2px threshold instead of 12px step jitter)
    LaunchedEffect(playheadMs, zoomPxPerSec) {
        val targetPx = with(density) { ((playheadMs / 1000f) * dpPerSec.toPx()).roundToInt() }
        if (!scrollState.isScrollInProgress && kotlin.math.abs(scrollState.value - targetPx) > 2) {
            scrollState.scrollTo(targetPx.coerceIn(0, scrollState.maxValue))
        }
    }

    // Sync manual horizontal scroll back to playhead
    LaunchedEffect(scrollState.isScrollInProgress) {
        snapshotFlow { scrollState.value to scrollState.isScrollInProgress }
            .collect { (px, dragging) ->
                if (dragging) {
                    val ms = with(density) { ((px / dpPerSec.toPx()) * 1000f).toLong() }
                    onSeekMs(ms.coerceIn(0L, totalMs))
                }
            }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF0D0D12)),
    ) {
        val halfWidth = maxWidth / 2
        val totalTimelineDp = dpPerSec * (totalMs / 1000f)

        Column(modifier = Modifier.fillMaxSize()) {
            // Zoom & Time Ruler Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(MrcutColors.Surface)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "TIMELINE · ${project.clips.size} CLIP",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.8.sp),
                    color = MrcutColors.TextMuted,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = { onZoomChange(zoomPxPerSec - 14f) },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(Icons.Rounded.ZoomOut, "Thu nhỏ", tint = MrcutColors.TextSecondary, modifier = Modifier.size(14.dp))
                    }
                    IconButton(
                        onClick = { onZoomChange(zoomPxPerSec + 14f) },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(Icons.Rounded.ZoomIn, "Phóng to", tint = MrcutColors.TextSecondary, modifier = Modifier.size(14.dp))
                    }
                }
            }

            // Scrollable Multi-track Canvas
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(scrollState)
                        .padding(horizontal = halfWidth, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 1. Time Ruler Ticks
                    TimeRulerRow(
                        totalMs = totalMs,
                        dpPerSec = dpPerSec,
                    )

                    // 2. Main Video Filmstrip Track (with CapCut Transition nodes between clips!)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        project.clips.forEachIndexed { idx, clip ->
                            val clipWidth = (dpPerSec * (clip.effectiveDurationMs / 1000f)).coerceAtLeast(36.dp)
                            val isSelected = clip.id == selectedClipId
                            VideoClipTrackItem(
                                clip = clip,
                                width = clipWidth,
                                dpPerSecPx = with(density) { dpPerSec.toPx() },
                                isSelected = isSelected,
                                frames = clipFilmstrips[clip.id].orEmpty(),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectClip(clip.id)
                                    val start = TimelineEngine.clipTimelineStartMs(project, clip.id)
                                    onSeekMs(start)
                                },
                                onDirectTrim = { newStart, newEnd ->
                                    onDirectTrimClip(clip.id, newStart, newEnd)
                                },
                            )

                            // Transition node between clip[idx] and clip[idx + 1]
                            if (idx < project.clips.lastIndex) {
                                var transMenu by remember(clip.id) { mutableStateOf(false) }
                                val hasTrans = clip.transitionOut != TransitionType.NONE
                                Box {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (hasTrans) MrcutColors.Primary else MrcutColors.SurfaceElevated)
                                            .border(
                                                1.dp,
                                                if (hasTrans) Color.White else MrcutColors.BorderLight,
                                                RoundedCornerShape(6.dp),
                                            )
                                            .clickable { transMenu = true },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = "Chuyển cảnh",
                                            tint = if (hasTrans) MrcutColors.OnPrimary else MrcutColors.TextSecondary,
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = transMenu,
                                        onDismissRequest = { transMenu = false },
                                        containerColor = MrcutColors.SurfaceElevated,
                                    ) {
                                        TransitionType.entries.forEach { t ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = if (clip.transitionOut == t) "✓ ${t.label}" else t.label,
                                                        color = if (clip.transitionOut == t) MrcutColors.Primary else MrcutColors.TextPrimary,
                                                    )
                                                },
                                                onClick = {
                                                    transMenu = false
                                                    onSetTransition(clip.id, t)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Append Video "+" Button
                        Box(
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MrcutColors.SurfaceElevated)
                                .border(1.dp, MrcutColors.BorderLight, RoundedCornerShape(10.dp))
                                .clickable(onClick = onAddClipClick),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Thêm clip",
                                tint = MrcutColors.Primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    // 3. Text & Sticker Overlay Track
                    if (project.textOverlays.isNotEmpty() || project.stickerOverlays.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .width(totalTimelineDp.coerceAtLeast(120.dp))
                                .height(26.dp),
                        ) {
                            project.textOverlays.forEach { item ->
                                val offsetX = dpPerSec * (item.startMs / 1000f)
                                val w = (dpPerSec * ((item.endMs - item.startMs).coerceAtLeast(300L) / 1000f)).coerceAtLeast(44.dp)
                                val selected = item.id == selectedTextId
                                Box(
                                    modifier = Modifier
                                        .offset(x = offsetX)
                                        .width(w)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MrcutColors.TrackText.copy(alpha = if (selected) 0.95f else 0.7f))
                                        .border(
                                            width = if (selected) 1.5.dp else 0.5.dp,
                                            color = if (selected) Color.White else Color.Transparent,
                                            shape = RoundedCornerShape(6.dp),
                                        )
                                        .clickable {
                                            onSelectText(item.id)
                                            onSeekMs(item.startMs)
                                        }
                                        .padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        text = "T ${item.text}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            project.stickerOverlays.forEach { item ->
                                val offsetX = dpPerSec * (item.startMs / 1000f)
                                val w = (dpPerSec * ((item.endMs - item.startMs).coerceAtLeast(300L) / 1000f)).coerceAtLeast(38.dp)
                                val selected = item.id == selectedStickerId
                                Box(
                                    modifier = Modifier
                                        .offset(x = offsetX)
                                        .width(w)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MrcutColors.TrackSticker.copy(alpha = if (selected) 0.95f else 0.72f))
                                        .border(
                                            width = if (selected) 1.5.dp else 0.5.dp,
                                            color = if (selected) Color.White else Color.Transparent,
                                            shape = RoundedCornerShape(6.dp),
                                        )
                                        .clickable {
                                            onSelectSticker(item.id)
                                            onSeekMs(item.startMs)
                                        }
                                        .padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        text = item.emoji,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    // 4. Audio (BGM) Track with real Audio Waveform
                    val audio = project.audioTrack
                    if (audio != null) {
                        val audioDuration = audio.effectiveDurationMs.coerceAtMost(totalMs)
                        val audioWidth = (dpPerSec * (audioDuration / 1000f)).coerceAtLeast(80.dp)
                        Box(
                            modifier = Modifier
                                .width(audioWidth)
                                .height(26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MrcutColors.TrackAudio.copy(alpha = 0.85f))
                                .clickable(onClick = onAddAudioClick),
                        ) {
                            if (bgmWaveform.isNotEmpty()) {
                                WaveformBarsCanvas(bars = bgmWaveform, color = Color.White.copy(alpha = 0.38f))
                            }
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.MusicNote, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                Text(
                                    text = audio.displayName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .height(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MrcutColors.SurfaceElevated)
                                .border(1.dp, MrcutColors.Border, RoundedCornerShape(6.dp))
                                .clickable(onClick = onAddAudioClick)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.MusicNote, null, tint = MrcutColors.TextSecondary, modifier = Modifier.size(12.dp))
                            Text(
                                text = "+ Thêm nhạc nền",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = MrcutColors.TextSecondary,
                            )
                        }
                    }

                    // 5. Independent Voiceover / SFX Track with real Audio Waveform
                    val vo = project.voiceoverTrack
                    if (vo != null) {
                        val voDur = vo.effectiveDurationMs.coerceAtMost(totalMs)
                        val voWidth = (dpPerSec * (voDur / 1000f)).coerceAtLeast(86.dp)
                        val voOffset = dpPerSec * (vo.startOnTimelineMs / 1000f)
                        Box(
                            modifier = Modifier
                                .offset(x = voOffset)
                                .width(voWidth)
                                .height(26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MrcutColors.Secondary.copy(alpha = 0.88f))
                                .clickable(onClick = onVoiceoverClick),
                        ) {
                            if (voiceoverWaveform.isNotEmpty()) {
                                WaveformBarsCanvas(bars = voiceoverWaveform, color = Color.White.copy(alpha = 0.42f))
                            }
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.RecordVoiceOver, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                Text(
                                    text = if (project.autoDuckingEnabled && project.audioTrack != null) {
                                        "${vo.displayName} · Duck"
                                    } else {
                                        vo.displayName
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Fixed Center Playhead Needle (CapCut Signature)
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxHeight()
                        .width(14.dp)
                        .pointerInput(totalMs, zoomPxPerSec) {
                            detectHorizontalDragGestures { change, dragAmount ->
                                change.consume()
                                val deltaMs = ((dragAmount / dpPerSec.toPx()) * 1000f).toLong()
                                onSeekMs((playheadMs + deltaMs).coerceIn(0L, totalMs))
                            }
                        },
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MrcutColors.Primary),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(2.dp)
                            .background(Color.White),
                    )
                }
            }
        }
    }
}

@Composable
private fun TimeRulerRow(totalMs: Long, dpPerSec: Dp) {
    val totalSecs = ((totalMs / 1000L) + 1).toInt().coerceAtLeast(2)
    Box(
        modifier = Modifier
            .width(dpPerSec * totalSecs)
            .height(18.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val secPx = dpPerSec.toPx()
            for (s in 0..totalSecs) {
                val x = s * secPx
                drawLine(
                    color = Color(0xFF475569),
                    start = Offset(x, size.height * 0.45f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.5f,
                )
                val halfX = x + secPx * 0.5f
                if (halfX < size.width) {
                    drawLine(
                        color = Color(0xFF334155),
                        start = Offset(halfX, size.height * 0.72f),
                        end = Offset(halfX, size.height),
                        strokeWidth = 1f,
                    )
                }
            }
        }
        for (s in 0..totalSecs step 2) {
            Text(
                text = String.format("%02d:%02d", s / 60, s % 60),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = MrcutColors.TextMuted,
                modifier = Modifier.offset(x = dpPerSec * s + 2.dp),
            )
        }
    }
}

@Composable
private fun WaveformBarsCanvas(bars: List<Float>, color: Color) {
    Canvas(modifier = Modifier.fillMaxSize().padding(vertical = 3.dp)) {
        if (bars.isEmpty()) return@Canvas
        val barW = (size.width / bars.size).coerceAtLeast(2f)
        val midY = size.height / 2f
        bars.forEachIndexed { idx, amp ->
            val halfH = (amp.coerceIn(0.1f, 1f) * midY).coerceAtLeast(2f)
            val x = idx * barW + barW * 0.5f
            drawLine(
                color = color,
                start = Offset(x, midY - halfH),
                end = Offset(x, midY + halfH),
                strokeWidth = (barW * 0.55f).coerceIn(1.5f, 4f),
            )
        }
    }
}

@Composable
private fun VideoClipTrackItem(
    clip: VideoClip,
    width: Dp,
    dpPerSecPx: Float,
    isSelected: Boolean,
    frames: List<Bitmap>,
    onClick: () -> Unit,
    onDirectTrim: (Long, Long) -> Unit,
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MrcutColors.TrackVideo)
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) MrcutColors.Primary else MrcutColors.Border,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick),
    ) {
        // Filmstrip thumbnails
        if (frames.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxSize()) {
                frames.forEach { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        }

        // Subtle gradient scrim for legibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x44000000)),
        )

        // Interactive Direct Trim Handles on left & right edges of selected clip!
        if (isSelected) {
            val latestClip by rememberUpdatedState(clip)
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(14.dp)
                    .fillMaxHeight()
                    .background(MrcutColors.Primary)
                    .pointerInput(clip.id, dpPerSecPx) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            val deltaMs = ((dragAmount / dpPerSecPx.coerceAtLeast(10f)) * 1000f * latestClip.speed).toLong()
                            val newStart = (latestClip.trimStartMs + deltaMs).coerceIn(0L, latestClip.trimEndMs - 300L)
                            onDirectTrim(newStart, latestClip.trimEndMs)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(2.dp).height(18.dp).background(MrcutColors.OnPrimary))
            }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(14.dp)
                    .fillMaxHeight()
                    .background(MrcutColors.Primary)
                    .pointerInput(clip.id, dpPerSecPx) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            val deltaMs = ((dragAmount / dpPerSecPx.coerceAtLeast(10f)) * 1000f * latestClip.speed).toLong()
                            val newEnd = (latestClip.trimEndMs + deltaMs).coerceIn(latestClip.trimStartMs + 300L, latestClip.sourceDurationMs)
                            onDirectTrim(latestClip.trimStartMs, newEnd)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(2.dp).height(18.dp).background(MrcutColors.OnPrimary))
            }
        }

        // Clip badges
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = TimelineEngine.formatShortDuration(clip.effectiveDurationMs),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                color = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
            if (clip.speed != 1.0f) {
                Text(
                    text = "${clip.speed}x",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                    color = MrcutColors.Primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xBB041318))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            if (clip.isMuted) {
                Icon(
                    imageVector = Icons.Rounded.VolumeOff,
                    contentDescription = "Tắt tiếng",
                    tint = MrcutColors.Secondary,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}
