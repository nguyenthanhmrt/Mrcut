package com.mrcut.editor.ui.editor

import android.graphics.BitmapFactory
import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mrcut.editor.engine.TimelineEngine
import com.mrcut.editor.model.*
import com.mrcut.editor.ui.MrcutColors
import com.mrcut.editor.ui.audio.AudioStudioTab
import com.mrcut.editor.ui.export.ExportDialog
import com.mrcut.editor.ui.viewmodel.EditorUiState
import com.mrcut.editor.ui.viewmodel.EditorViewModel
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(
    state: EditorUiState,
    exportState: ExportState,
    viewModel: EditorViewModel,
    onAddClips: () -> Unit,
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
    val context = LocalContext.current

    // Primary video player tuned for 12GB RAM flagship + 120Hz LTPO display
    val videoPlayer = remember {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 500, 1_500)
            .setBackBuffer(15_000, true) // Instant backward scrubbing without re-decoding
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_OFF
                // Keep Vivo X200 Pro 120Hz LTPO display at 120Hz instead of dropping to video's 30fps!
                videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
            }
    }
    // Optional background audio player (BGM)
    val audioPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    // Independent voiceover player (VieNeu AI / Live Mic Recording)
    val voicePlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            videoPlayer.release()
            audioPlayer.release()
            voicePlayer.release()
        }
    }

    var loadedClipUri by remember { mutableStateOf<String?>(null) }
    var loadedAudioUri by remember { mutableStateOf<String?>(null) }
    var loadedVoiceUri by remember { mutableStateOf<String?>(null) }

    val currentLocation = remember(project, state.playheadMs) {
        TimelineEngine.locatePlayhead(project, state.playheadMs)
    }
    val activeClip = currentLocation?.clip

    // Sync active video clip & parameters to ExoPlayer
    LaunchedEffect(activeClip?.id, activeClip?.uriString, activeClip?.speed, activeClip?.volume, activeClip?.isMuted) {
        val clip = activeClip ?: return@LaunchedEffect
        if (loadedClipUri != clip.uriString) {
            loadedClipUri = clip.uriString
            videoPlayer.setMediaItem(MediaItem.fromUri(clip.uriString))
            videoPlayer.prepare()
        }
        videoPlayer.playbackParameters = PlaybackParameters(clip.speed.coerceIn(0.25f, 4.0f))
        videoPlayer.volume = if (clip.isMuted) 0f else clip.volume.coerceIn(0f, 1.5f)
    }

    // Sync background audio track to audioPlayer
    LaunchedEffect(project.audioTrack?.uriString, project.audioTrack?.volume) {
        val track = project.audioTrack
        if (track == null) {
            audioPlayer.stop()
            audioPlayer.clearMediaItems()
            loadedAudioUri = null
        } else {
            if (loadedAudioUri != track.uriString) {
                loadedAudioUri = track.uriString
                audioPlayer.setMediaItem(MediaItem.fromUri(track.uriString))
                audioPlayer.prepare()
            }
            audioPlayer.volume = track.volume.coerceIn(0f, 1.5f)
        }
    }

    // Sync independent voiceover track to voicePlayer
    LaunchedEffect(project.voiceoverTrack?.uriString, project.voiceoverTrack?.volume) {
        val vo = project.voiceoverTrack
        if (vo == null) {
            voicePlayer.stop()
            voicePlayer.clearMediaItems()
            loadedVoiceUri = null
        } else {
            if (loadedVoiceUri != vo.uriString) {
                loadedVoiceUri = vo.uriString
                voicePlayer.setMediaItem(MediaItem.fromUri(vo.uriString))
                voicePlayer.prepare()
            }
            voicePlayer.volume = vo.volume.coerceIn(0f, 1.8f)
        }
    }

    // Live Auto-Ducking: duck BGM to 25% when voiceover is active
    LaunchedEffect(state.playheadMs, project.autoDuckingEnabled, project.audioTrack, project.voiceoverTrack) {
        val bgm = project.audioTrack ?: return@LaunchedEffect
        val vo = project.voiceoverTrack
        val isDucking = project.autoDuckingEnabled && vo != null &&
            state.playheadMs in vo.startOnTimelineMs..(vo.startOnTimelineMs + vo.effectiveDurationMs)
        val targetVol = if (isDucking) bgm.volume * 0.25f else bgm.volume
        audioPlayer.volume = targetVol.coerceIn(0f, 1.5f)
    }

    // Seek videoPlayer, audioPlayer & voicePlayer when user scrubs while paused (instant CLOSEST_SYNC)
    LaunchedEffect(state.playheadMs, state.isPlaying, activeClip?.id) {
        val loc = currentLocation ?: return@LaunchedEffect
        if (!state.isPlaying) {
            videoPlayer.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            if (abs(videoPlayer.currentPosition - loc.sourcePositionMs) > 45L) {
                videoPlayer.seekTo(loc.sourcePositionMs)
            }
            project.audioTrack?.let { audio ->
                val audioPos = (audio.trimStartMs + state.playheadMs).coerceAtMost(audio.trimEndMs)
                if (abs(audioPlayer.currentPosition - audioPos) > 80L) {
                    audioPlayer.seekTo(audioPos)
                }
            }
            project.voiceoverTrack?.let { vo ->
                val voPos = (vo.trimStartMs + state.playheadMs).coerceAtMost(vo.trimEndMs)
                if (abs(voicePlayer.currentPosition - voPos) > 80L) {
                    voicePlayer.seekTo(voPos)
                }
            }
        }
    }

    // Master VSYNC-locked 120Hz playback loop (smooth pixel-by-pixel timeline glide)
    LaunchedEffect(state.isPlaying, project.id) {
        if (!state.isPlaying) {
            videoPlayer.playWhenReady = false
            audioPlayer.playWhenReady = false
            voicePlayer.playWhenReady = false
            return@LaunchedEffect
        }

        videoPlayer.setSeekParameters(SeekParameters.EXACT)
        val startLoc = TimelineEngine.locatePlayhead(project, state.playheadMs)
        if (startLoc != null) {
            if (loadedClipUri != startLoc.clip.uriString) {
                loadedClipUri = startLoc.clip.uriString
                videoPlayer.setMediaItem(MediaItem.fromUri(startLoc.clip.uriString))
                videoPlayer.prepare()
            }
            videoPlayer.seekTo(startLoc.sourcePositionMs)
            videoPlayer.playWhenReady = true
        }
        project.audioTrack?.let { audio ->
            val audioPos = (audio.trimStartMs + state.playheadMs).coerceAtMost(audio.trimEndMs)
            audioPlayer.seekTo(audioPos)
            audioPlayer.playWhenReady = true
        }
        project.voiceoverTrack?.let { vo ->
            val voPos = (vo.trimStartMs + state.playheadMs).coerceAtMost(vo.trimEndMs)
            if (state.playheadMs < vo.effectiveDurationMs) {
                voicePlayer.seekTo(voPos)
                voicePlayer.playWhenReady = true
            }
        }

        var lastFrameMs = withFrameMillis { it }
        while (state.isPlaying) {
            val frameMs = withFrameMillis { it }
            val dt = (frameMs - lastFrameMs).coerceIn(1L, 64L)
            lastFrameMs = frameMs

            val latestProject = viewModel.uiState.value.activeProject ?: break
            val total = latestProject.totalDurationMs
            val nextMs = viewModel.uiState.value.playheadMs + dt
            if (nextMs >= total) {
                viewModel.setPlayheadMs(total)
                viewModel.setPlaying(false)
                videoPlayer.playWhenReady = false
                audioPlayer.playWhenReady = false
                voicePlayer.playWhenReady = false
                break
            }

            val prevLoc = TimelineEngine.locatePlayhead(latestProject, viewModel.uiState.value.playheadMs)
            val nextLoc = TimelineEngine.locatePlayhead(latestProject, nextMs)
            viewModel.setPlayheadMs(nextMs)

            if (nextLoc != null && prevLoc?.clip?.id != nextLoc.clip.id) {
                if (loadedClipUri != nextLoc.clip.uriString) {
                    loadedClipUri = nextLoc.clip.uriString
                    videoPlayer.setMediaItem(MediaItem.fromUri(nextLoc.clip.uriString))
                    videoPlayer.prepare()
                }
                videoPlayer.playbackParameters = PlaybackParameters(nextLoc.clip.speed.coerceIn(0.25f, 4.0f))
                videoPlayer.volume = if (nextLoc.clip.isMuted) 0f else nextLoc.clip.volume.coerceIn(0f, 1.5f)
                videoPlayer.seekTo(nextLoc.sourcePositionMs)
                videoPlayer.playWhenReady = true
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MrcutColors.Background)
            .statusBarsPadding(),
    ) {
        // 1. Top Bar
        EditorTopBar(
            project = project,
            exportConfig = state.exportConfig,
            onBack = { viewModel.closeEditor() },
            onCaptureCover = { viewModel.captureCoverAtPlayhead() },
            onResolutionClick = { viewModel.openExportSheet() },
            onExportClick = { viewModel.openExportSheet() },
        )

        // 2. Video Preview Stage
        VideoPreviewStage(
            project = project,
            activeClip = activeClip,
            playheadMs = state.playheadMs,
            selectedTextId = state.selectedTextId,
            selectedImageId = state.selectedImageId,
            selectedStickerId = state.selectedStickerId,
            videoPlayer = videoPlayer,
            onSelectText = { viewModel.selectText(it) },
            onMoveText = { id, xFrac, yFrac ->
                viewModel.updateTextOverlay(id) { it.copy(xFraction = xFrac, yFraction = yFrac) }
            },
            onSelectImage = { viewModel.selectImage(it) },
            onMoveImage = { id, xFrac, yFrac ->
                viewModel.updateImageOverlay(id) { it.copy(xFraction = xFrac, yFraction = yFrac) }
            },
            onSelectSticker = { viewModel.selectSticker(it) },
            onMoveSticker = { id, xFrac, yFrac ->
                viewModel.updateStickerOverlay(id) { it.copy(xFraction = xFrac, yFraction = yFrac) }
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(if (state.isFullscreenPreview) 1f else 0.48f),
        )

        // 3. Transport Bar (Timecode, Play/Pause, Undo/Redo, Fullscreen)
        TransportControlBar(
            playheadMs = state.playheadMs,
            totalMs = project.totalDurationMs,
            isPlaying = state.isPlaying,
            canUndo = state.canUndo,
            canRedo = state.canRedo,
            isFullscreen = state.isFullscreenPreview,
            onTogglePlay = { viewModel.togglePlayPause() },
            onUndo = { viewModel.undo() },
            onRedo = { viewModel.redo() },
            onToggleFullscreen = { viewModel.toggleFullscreenPreview() },
        )

        if (!state.isFullscreenPreview) {
            // 4. Multi-track Interactive Timeline
            MultiTrackTimeline(
                project = project,
                playheadMs = state.playheadMs,
                selectedClipId = state.selectedClipId,
                selectedTextId = state.selectedTextId,
                selectedStickerId = state.selectedStickerId,
                zoomPxPerSec = state.zoomPxPerSec,
                clipFilmstrips = state.clipFilmstrips,
                bgmWaveform = state.bgmWaveform,
                voiceoverWaveform = state.voiceoverWaveform,
                onSeekMs = { ms ->
                    viewModel.setPlaying(false)
                    viewModel.setPlayheadMs(ms)
                },
                onSelectClip = { viewModel.selectClip(it) },
                onDirectTrimClip = { id, newStart, newEnd -> viewModel.trimClipById(id, newStart, newEnd) },
                onSelectText = { viewModel.selectText(it) },
                onSelectSticker = { viewModel.selectSticker(it) },
                onAddClipClick = onAddClips,
                onAddAudioClick = {
                    if (project.audioTrack == null) {
                        onPickAudio()
                    } else {
                        viewModel.setActiveTool(EditorTool.AUDIO)
                    }
                },
                onVoiceoverClick = { viewModel.setActiveTool(EditorTool.AUDIO) },
                onSetTransition = { clipId, t -> viewModel.setClipTransition(clipId, t) },
                onZoomChange = { viewModel.setZoom(it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.32f),
            )

            // 5. Active Context Tool Panel (slides inline above dock)
            ActiveToolPanel(
                state = state,
                viewModel = viewModel,
                onPickAudio = onPickAudio,
                onPickImageOverlay = onPickImageOverlay,
                onPickCloneAudio = onPickCloneAudio,
                onOpenAudioStudio = onOpenAudioStudio,
                onPickSrtFile = onPickSrtFile,
                onExportSrtFile = onExportSrtFile,
                onStartLiveRecording = onStartLiveRecording,
                onStartSpeechDictation = onStartSpeechDictation,
            )

            // 6. CapCut Bottom Tool Dock
            BottomToolDock(
                activeTool = state.activeTool,
                onSelectTool = { viewModel.setActiveTool(it) },
            )
        }
    }

    // AI Social Copy (Title & Hashtags) Dialog
    state.socialCopyResult?.let { copyText ->
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { viewModel.dismissSocialCopy() },
            containerColor = MrcutColors.SurfaceElevated,
            title = { Text("✨ AI Gợi ý Tiêu đề & Hashtag", color = MrcutColors.TextPrimary) },
            text = {
                Text(
                    text = copyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MrcutColors.TextPrimary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(copyText))
                        viewModel.dismissSocialCopy()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MrcutColors.Primary, contentColor = MrcutColors.OnPrimary),
                ) {
                    Text("Sao chép")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissSocialCopy() }) {
                    Text("Đóng", color = MrcutColors.TextSecondary)
                }
            },
        )
    }

    // Export Modal Dialog
    if (state.showExportSheet) {
        ExportDialog(
            project = project,
            config = state.exportConfig,
            exportState = exportState,
            onConfigChange = { viewModel.updateExportConfig(it) },
            onStartExport = { viewModel.startExport() },
            onCancelExport = { viewModel.cancelExport() },
            onDismiss = { viewModel.closeExportSheet() },
        )
    }
}

@Composable
private fun EditorTopBar(
    project: MrcutProject,
    exportConfig: ExportConfig,
    onBack: () -> Unit,
    onCaptureCover: () -> Unit,
    onResolutionClick: () -> Unit,
    onExportClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(MrcutColors.Surface)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.Rounded.Close, "Đóng trình sửa", tint = MrcutColors.TextPrimary)
        }

        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MrcutColors.SurfaceElevated,
            border = androidx.compose.foundation.BorderStroke(1.dp, MrcutColors.Border),
            modifier = Modifier.clickable(onClick = onResolutionClick),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${exportConfig.resolution.label} · ${project.aspectRatio.label}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MrcutColors.TextPrimary,
                )
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    null,
                    tint = MrcutColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = onCaptureCover, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.PhotoCamera, "Chụp ảnh bìa HD", tint = MrcutColors.TextPrimary, modifier = Modifier.size(20.dp))
            }
            Button(
                onClick = onExportClick,
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                modifier = Modifier.height(34.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MrcutColors.Primary,
                    contentColor = MrcutColors.OnPrimary,
                ),
            ) {
                Text(
                    text = "Xuất",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold, fontSize = 13.sp),
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPreviewStage(
    project: MrcutProject,
    activeClip: VideoClip?,
    playheadMs: Long,
    selectedTextId: String?,
    selectedImageId: String?,
    selectedStickerId: String?,
    videoPlayer: ExoPlayer,
    onSelectText: (String) -> Unit,
    onMoveText: (String, Float, Float) -> Unit,
    onSelectImage: (String) -> Unit,
    onMoveImage: (String, Float, Float) -> Unit,
    onSelectSticker: (String) -> Unit,
    onMoveSticker: (String, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetRatio = project.aspectRatio.ratio ?: (9f / 16f)
    var stageSize by remember { mutableStateOf(IntSize(1, 1)) }

    Box(
        modifier = modifier
            .background(Color.Black)
            .padding(vertical = 8.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(targetRatio, matchHeightConstraintsFirst = targetRatio < 1f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF050508))
                .border(1.dp, MrcutColors.Border, RoundedCornerShape(10.dp))
                .onSizeChanged { stageSize = it },
        ) {
            // ExoPlayer Surface
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        player = videoPlayer
                    }
                },
                update = { view ->
                    if (view.player !== videoPlayer) view.player = videoPlayer
                    view.resizeMode = if (project.blurBackground) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        rotationZ = (activeClip?.rotationDegrees ?: 0).toFloat()
                        scaleX = if (activeClip?.flipHorizontal == true) -1f else 1f
                    },
            )

            // Live Filter / Brightness Preview Scrim
            activeClip?.let { clip ->
                val tintOverlay = computePreviewTint(clip)
                if (tintOverlay.alpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(tintOverlay),
                    )
                }
            }

            // Live Transition Preview Scrim (Fade to Black / Flash White at clip seams)
            val transitionScrim = computeTransitionOverlay(project, playheadMs)
            if (transitionScrim.alpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(transitionScrim),
                )
            }

            // Visible Text Overlays (Draggable + Live Animated!)
            project.textOverlays
                .filter { playheadMs in it.startMs..it.endMs }
                .forEach { item ->
                    val isSelected = item.id == selectedTextId
                    var dragX by remember(item.id, item.xFraction) { mutableFloatStateOf(item.xFraction) }
                    var dragY by remember(item.id, item.yFraction) { mutableFloatStateOf(item.yFraction) }

                    val inP = ((playheadMs - item.startMs).toFloat() / 280f).coerceIn(0f, 1f)
                    val outP = ((item.endMs - playheadMs).toFloat() / 200f).coerceIn(0f, 1f)
                    val animAlpha = when (item.animation) {
                        TextAnimation.NONE -> 1f
                        TextAnimation.FADE, TextAnimation.SLIDE_UP -> minOf(inP, outP)
                        TextAnimation.POP -> minOf(inP * 1.4f, outP).coerceIn(0f, 1f)
                    }
                    val animScale = if (item.animation == TextAnimation.POP) 0.65f + 0.35f * inP else 1f
                    val animShiftY = if (item.animation == TextAnimation.SLIDE_UP) (1f - inP) * 26f else 0f

                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = ((dragX - 0.5f) * stageSize.width).roundToInt(),
                                    y = ((dragY - 0.5f) * stageSize.height).roundToInt(),
                                )
                            }
                            .align(Alignment.Center)
                            .graphicsLayer {
                                alpha = animAlpha
                                scaleX = animScale
                                scaleY = animScale
                                translationY = animShiftY
                            }
                            .pointerInput(item.id, stageSize) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val w = stageSize.width.coerceAtLeast(1).toFloat()
                                    val h = stageSize.height.coerceAtLeast(1).toFloat()
                                    dragX = (dragX + dragAmount.x / w).coerceIn(0.08f, 0.92f)
                                    dragY = (dragY + dragAmount.y / h).coerceIn(0.08f, 0.92f)
                                    onMoveText(item.id, dragX, dragY)
                                }
                            }
                            .clickable { onSelectText(item.id) }
                            .then(
                                if (isSelected) {
                                    Modifier.border(1.5.dp, MrcutColors.Primary, RoundedCornerShape(8.dp))
                                } else {
                                    Modifier
                                }
                            )
                            .padding(2.dp),
                    ) {
                        val bgColor = item.style.backgroundColor?.let { Color(it) } ?: Color.Transparent
                        val baseColor = Color(item.customTextColor ?: item.style.textColor)
                        val fontFam = when (item.fontFamily) {
                            TextFontFamily.DEFAULT -> FontFamily.Default
                            TextFontFamily.SERIF -> FontFamily.Serif
                            TextFontFamily.MONOSPACE -> FontFamily.Monospace
                            TextFontFamily.CURSIVE -> FontFamily.Cursive
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(bgColor)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            if (item.karaokeEnabled) {
                                val words = item.text.trim().split(Regex("\\s+"))
                                val dur = (item.endMs - item.startMs).coerceAtLeast(200L)
                                val prog = ((playheadMs - item.startMs).toFloat() / dur.toFloat()).coerceIn(0f, 0.999f)
                                val activeWordIdx = (prog * words.size.coerceAtLeast(1)).toInt()
                                val annotated = buildAnnotatedString {
                                    words.forEachIndexed { wi, w ->
                                        if (wi > 0) append(' ')
                                        if (wi == activeWordIdx) {
                                            withStyle(SpanStyle(color = Color(item.highlightColorHex), fontWeight = FontWeight.Black)) {
                                                append(w)
                                            }
                                        } else {
                                            withStyle(SpanStyle(color = baseColor)) {
                                                append(w)
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = annotated,
                                    fontSize = (item.fontSizeSp * 0.72f).sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = fontFam,
                                    textAlign = TextAlign.Center,
                                )
                            } else {
                                Text(
                                    text = item.text,
                                    fontSize = (item.fontSizeSp * 0.72f).sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = fontFam,
                                    color = baseColor,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }

            // Visible Image / Logo / Watermark Overlays (Draggable!)
            val ctx = LocalContext.current
            project.imageOverlays
                .filter { playheadMs in it.startMs..it.endMs }
                .forEach { img ->
                    val isSelected = img.id == selectedImageId
                    val bmp = remember(img.uriString) {
                        runCatching {
                            ctx.contentResolver.openInputStream(Uri.parse(img.uriString))?.use {
                                BitmapFactory.decodeStream(it)
                            }
                        }.getOrNull()
                    }
                    if (bmp != null) {
                        var dragX by remember(img.id, img.xFraction) { mutableFloatStateOf(img.xFraction) }
                        var dragY by remember(img.id, img.yFraction) { mutableFloatStateOf(img.yFraction) }
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        x = ((dragX - 0.5f) * stageSize.width).roundToInt(),
                                        y = ((dragY - 0.5f) * stageSize.height).roundToInt(),
                                    )
                                }
                                .align(Alignment.Center)
                                .size((140f * img.scale).dp)
                                .graphicsLayer { alpha = img.opacity }
                                .pointerInput(img.id, stageSize) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val w = stageSize.width.coerceAtLeast(1).toFloat()
                                        val h = stageSize.height.coerceAtLeast(1).toFloat()
                                        dragX = (dragX + dragAmount.x / w).coerceIn(0.05f, 0.95f)
                                        dragY = (dragY + dragAmount.y / h).coerceIn(0.05f, 0.95f)
                                        onMoveImage(img.id, dragX, dragY)
                                    }
                                }
                                .clickable { onSelectImage(img.id) }
                                .then(
                                    if (isSelected) Modifier.border(1.5.dp, MrcutColors.Primary, RoundedCornerShape(6.dp))
                                    else Modifier
                                ),
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Ảnh phủ",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }

            // Visible Sticker Overlays (Draggable!)
            project.stickerOverlays
                .filter { playheadMs in it.startMs..it.endMs }
                .forEach { item ->
                    val isSelected = item.id == selectedStickerId
                    var dragX by remember(item.id, item.xFraction) { mutableFloatStateOf(item.xFraction) }
                    var dragY by remember(item.id, item.yFraction) { mutableFloatStateOf(item.yFraction) }

                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = ((dragX - 0.5f) * stageSize.width).roundToInt(),
                                    y = ((dragY - 0.5f) * stageSize.height).roundToInt(),
                                )
                            }
                            .align(Alignment.Center)
                            .pointerInput(item.id, stageSize) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val w = stageSize.width.coerceAtLeast(1).toFloat()
                                    val h = stageSize.height.coerceAtLeast(1).toFloat()
                                    dragX = (dragX + dragAmount.x / w).coerceIn(0.08f, 0.92f)
                                    dragY = (dragY + dragAmount.y / h).coerceIn(0.08f, 0.92f)
                                    onMoveSticker(item.id, dragX, dragY)
                                }
                            }
                            .clickable { onSelectSticker(item.id) }
                            .then(
                                if (isSelected) {
                                    Modifier.border(1.5.dp, MrcutColors.Warning, RoundedCornerShape(10.dp))
                                } else {
                                    Modifier
                                }
                            )
                            .padding(4.dp),
                    ) {
                        Text(
                            text = item.emoji,
                            fontSize = (30f * item.scale).sp,
                        )
                    }
                }

            // Filter badge indicator
            if (activeClip != null && activeClip.filter != FilterPreset.NONE) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x99000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = activeClip.filter.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = MrcutColors.Primary,
                    )
                }
            }
        }
    }
}

private fun computeTransitionOverlay(project: MrcutProject, playheadMs: Long): Color {
    var cursor = 0L
    for (idx in 0 until project.clips.lastIndex) {
        val clip = project.clips[idx]
        cursor += clip.effectiveDurationMs
        if (clip.transitionOut == TransitionType.FADE_BLACK || clip.transitionOut == TransitionType.FLASH_WHITE) {
            val half = (clip.transitionDurationMs / 2L).coerceAtLeast(100L)
            val dist = abs(playheadMs - cursor)
            if (dist < half) {
                val strength = (1f - dist.toFloat() / half.toFloat()).coerceIn(0f, 1f)
                val base = if (clip.transitionOut == TransitionType.FLASH_WHITE) Color.White else Color.Black
                return base.copy(alpha = strength)
            }
        }
    }
    return Color.Transparent
}

private fun computePreviewTint(clip: VideoClip): Color {
    val intensity = clip.filterIntensity.coerceIn(0f, 1f)
    return when (clip.filter) {
        FilterPreset.NONE -> when {
            clip.brightness > 0.04f -> Color.White.copy(alpha = (clip.brightness * 0.35f).coerceIn(0f, 0.25f))
            clip.brightness < -0.04f -> Color.Black.copy(alpha = (-clip.brightness * 0.55f).coerceIn(0f, 0.35f))
            else -> Color.Transparent
        }
        FilterPreset.CINEMATIC -> Color(0xFF0EA5E9).copy(alpha = 0.14f * intensity)
        FilterPreset.WARM -> Color(0xFFF59E0B).copy(alpha = 0.16f * intensity)
        FilterPreset.COOL -> Color(0xFF38BDF8).copy(alpha = 0.18f * intensity)
        FilterPreset.BW -> Color(0xFF94A3B8).copy(alpha = 0.28f * intensity)
        FilterPreset.VINTAGE -> Color(0xFFB45309).copy(alpha = 0.20f * intensity)
        FilterPreset.VIVID -> Color(0xFFEC4899).copy(alpha = 0.10f * intensity)
        FilterPreset.FILM -> Color(0xFF78350F).copy(alpha = 0.18f * intensity)
        FilterPreset.NEON -> Color(0xFF7C3AED).copy(alpha = 0.20f * intensity)
        FilterPreset.DREAMY -> Color(0xFFF472B6).copy(alpha = 0.15f * intensity)
    }
}

@Composable
private fun TransportControlBar(
    playheadMs: Long,
    totalMs: Long,
    isPlaying: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    isFullscreen: Boolean,
    onTogglePlay: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(MrcutColors.Surface)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Timecode
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = TimelineEngine.formatTimecode(playheadMs),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MrcutColors.TextPrimary,
            )
            Text(
                text = " / ${TimelineEngine.formatTimecode(totalMs)}",
                style = MaterialTheme.typography.labelMedium,
                color = MrcutColors.TextMuted,
            )
        }

        // Play/Pause Center Button
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MrcutColors.SurfaceCard)
                .clickable(onClick = onTogglePlay),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (isPlaying) "Tạm dừng" else "Phát",
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }

        // Undo / Redo / Fullscreen
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Rounded.Undo,
                    "Hoàn tác",
                    tint = if (canUndo) MrcutColors.TextPrimary else MrcutColors.TextMuted.copy(alpha = 0.4f),
                    modifier = Modifier.size(19.dp),
                )
            }
            IconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Rounded.Redo,
                    "Làm lại",
                    tint = if (canRedo) MrcutColors.TextPrimary else MrcutColors.TextMuted.copy(alpha = 0.4f),
                    modifier = Modifier.size(19.dp),
                )
            }
            IconButton(onClick = onToggleFullscreen, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    "Toàn màn hình",
                    tint = MrcutColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
