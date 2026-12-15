package com.mrcut.editor.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mrcut.editor.engine.AutoSubEngine
import com.mrcut.editor.engine.AutoSubMode
import com.mrcut.editor.engine.CloudAsrProvider
import com.mrcut.editor.engine.CoverExporter
import com.mrcut.editor.engine.ModelCatalogClient
import com.mrcut.editor.engine.ProjectRepository
import com.mrcut.editor.engine.SampleVideoGenerator
import com.mrcut.editor.engine.SubtitleCue
import com.mrcut.editor.engine.SubtitleEngine
import com.mrcut.editor.engine.SubtitlePreset
import com.mrcut.editor.engine.TimelineEngine
import com.mrcut.editor.engine.TranslateEngineMode
import com.mrcut.editor.engine.TranslateLang
import com.mrcut.editor.engine.TranslateTone
import com.mrcut.editor.engine.TranslatorEngine
import com.mrcut.editor.engine.VideoAudioExtractor
import com.mrcut.editor.engine.WaveformExtractor
import com.mrcut.editor.engine.WhisperModelTier
import com.mrcut.editor.engine.WhisperModels
import com.mrcut.editor.model.*
import com.mrcut.editor.engine.VideoExporter
import com.mrcut.editor.voice.BuiltInSfx
import com.mrcut.editor.voice.ModelDownloadProgress
import com.mrcut.editor.voice.NanoModels
import com.mrcut.editor.voice.NanoVoiceSummary
import com.mrcut.editor.voice.SfxGenerator
import com.mrcut.editor.voice.VieNeuNano
import com.mrcut.editor.voice.VoiceEngineMode
import com.mrcut.editor.voice.VoiceRecorder
import com.mrcut.editor.voice.VoiceoverSynthesizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class EditorUiState(
    val projects: List<MrcutProject> = emptyList(),
    val activeProject: MrcutProject? = null,
    val selectedClipId: String? = null,
    val selectedTextId: String? = null,
    val selectedImageId: String? = null,
    val selectedStickerId: String? = null,
    val playheadMs: Long = 0L,
    val isPlaying: Boolean = false,
    val activeTool: EditorTool = EditorTool.NONE,
    val zoomPxPerSec: Float = 56f,
    val exportConfig: ExportConfig = ExportConfig(),
    val showExportSheet: Boolean = false,
    val isFullscreenPreview: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isBusy: Boolean = false,
    val toastMessage: String? = null,
    val coverThumbnails: Map<String, Bitmap> = emptyMap(),
    val clipFilmstrips: Map<String, List<Bitmap>> = emptyMap(),
    // BongAI Voice & Subtitle/Translation state
    val voiceEngine: VoiceEngineMode = VoiceEngineMode.VIENEU_NANO,
    val nanoVoices: List<NanoVoiceSummary> = emptyList(),
    val selectedNanoVoiceId: String = "Minh Quân",
    val voiceSpeed: Float = 1.0f,
    val hasNanoSynth: Boolean = false,
    val hasNanoClone: Boolean = false,
    val hasClonedVoice: Boolean = false,
    val nanoDiskMb: Int = 0,
    val voiceBusyText: String? = null,
    val translateSource: TranslateLang = TranslateLang.AUTO,
    val translateTarget: TranslateLang = TranslateLang.VI,
    val bilingualSub: Boolean = false,
    // v1.3.0 - v1.5.0 Auto-Sub, AI Context Translate & Auto-Dub state
    val autoSubMode: AutoSubMode = AutoSubMode.WHISPER_OFFLINE,
    val whisperTier: WhisperModelTier = WhisperModelTier.BASE,
    val cloudAsrProvider: CloudAsrProvider = CloudAsrProvider.GROQ,
    val cloudAsrApiKey: String = "",
    val hasWhisperTiny: Boolean = false,
    val hasWhisperBase: Boolean = false,
    val translateEngine: TranslateEngineMode = TranslateEngineMode.GOOGLE_GTX,
    val translateApiKey: String = "",
    val translateTone: TranslateTone = TranslateTone.VLOG,
    val translateGlossary: String = "",
    val availableAsrModels: List<String> = emptyList(),
    val selectedAsrModel: String = "",
    val availableTranslateModels: List<String> = emptyList(),
    val selectedTranslateModel: String = "",
    val isRefreshingModels: Boolean = false,
    val autoTranslateAfterSub: Boolean = true,
    val autoDubAfterSub: Boolean = false,
    val selectedSubPreset: SubtitlePreset = SubtitlePreset.NEWS_REVIEW,
    // v1.7.0 Waveforms & Social Copy
    val bgmWaveform: List<Float> = emptyList(),
    val voiceoverWaveform: List<Float> = emptyList(),
    val socialCopyResult: String? = null,
) {
    val hasSelectedWhisperModel: Boolean
        get() = if (whisperTier == WhisperModelTier.BASE) hasWhisperBase else hasWhisperTiny
}

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = ProjectRepository(application)
    private val prefs = application.getSharedPreferences("mrcut_prefs", Context.MODE_PRIVATE)
    val exporter = VideoExporter(application)
    val voiceRecorder = VoiceRecorder(application)

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    val exportState: StateFlow<ExportState> = exporter.exportState
    val modelDownloadProgress: StateFlow<ModelDownloadProgress> = NanoModels.progress
    val whisperDownloadProgress: StateFlow<ModelDownloadProgress> = WhisperModels.progress
    val isRecordingVoice: StateFlow<Boolean> = voiceRecorder.isRecording
    val recordingAmplitude: StateFlow<Float> = voiceRecorder.amplitude
    val recordingElapsedMs: StateFlow<Long> = voiceRecorder.elapsedMs

    private val undoStack = ArrayDeque<MrcutProject>()
    private val redoStack = ArrayDeque<MrcutProject>()
    private var asrModelFetchJob: kotlinx.coroutines.Job? = null
    private var transModelFetchJob: kotlinx.coroutines.Job? = null

    init {
        refreshProjects()
        refreshVoiceState()
    }

    fun refreshProjects() {
        viewModelScope.launch {
            val list = repo.loadProjects()
            _uiState.update { it.copy(projects = list) }
            list.forEach { project ->
                val firstUri = project.clips.firstOrNull()?.uriString ?: return@forEach
                if (_uiState.value.coverThumbnails[project.id] == null) {
                    launch {
                        repo.extractCoverThumbnail(firstUri)?.let { bmp ->
                            _uiState.update { st ->
                                st.copy(coverThumbnails = st.coverThumbnails + (project.id to bmp))
                            }
                        }
                    }
                }
            }
        }
    }

    fun createProjectFromUris(uris: List<Uri>, initialTool: EditorTool = EditorTool.NONE) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val clips = uris.map { uri ->
                persistUriPermission(uri)
                val info = repo.inspectMedia(uri)
                VideoClip(
                    uriString = info.uriString,
                    displayName = info.displayName,
                    sourceDurationMs = info.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = info.durationMs,
                )
            }
            val count = _uiState.value.projects.size + 1
            val project = MrcutProject(
                name = "Dự án Mrcut #$count",
                clips = clips,
            )
            openProjectInternal(project, initialTool)
            saveActiveProject()
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun createDemoProject() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, toastMessage = "Đang tạo video mẫu HD...") }
            runCatching {
                val sampleUri = SampleVideoGenerator.generateOrGetSample(getApplication())
                val info = repo.inspectMedia(sampleUri)
                val clip = VideoClip(
                    uriString = info.uriString,
                    displayName = "Mrcut_Demo.mp4",
                    sourceDurationMs = info.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = info.durationMs,
                )
                val introText = TextOverlayItem(
                    text = "Mrcut Studio",
                    startMs = 400L,
                    endMs = 3400L,
                    yFraction = 0.78f,
                    style = TextStylePreset.NEON_CYAN,
                )
                val sticker = StickerOverlayItem(
                    emoji = "🎬",
                    startMs = 600L,
                    endMs = 3600L,
                    xFraction = 0.80f,
                    yFraction = 0.22f,
                )
                val project = MrcutProject(
                    name = "Video mẫu Mrcut",
                    aspectRatio = AspectRatioPreset.PORTRAIT_9_16,
                    clips = listOf(clip),
                    textOverlays = listOf(introText),
                    stickerOverlays = listOf(sticker),
                )
                openProjectInternal(project, EditorTool.NONE)
                saveActiveProject()
            }.onFailure { err ->
                showToast("Không thể tạo video mẫu: ${err.localizedMessage}")
            }
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    fun openProject(project: MrcutProject) {
        openProjectInternal(project, EditorTool.NONE)
    }

    private fun openProjectInternal(project: MrcutProject, initialTool: EditorTool) {
        undoStack.clear()
        redoStack.clear()
        _uiState.update {
            it.copy(
                activeProject = project,
                selectedClipId = project.clips.firstOrNull()?.id,
                selectedTextId = null,
                selectedStickerId = null,
                playheadMs = 0L,
                isPlaying = false,
                activeTool = initialTool,
                canUndo = false,
                canRedo = false,
                showExportSheet = false,
            )
        }
        loadFilmstripsForProject(project)
        loadWaveformsForProject(project)
    }

    fun closeEditor() {
        saveActiveProject()
        exporter.reset()
        _uiState.update {
            it.copy(
                activeProject = null,
                isPlaying = false,
                showExportSheet = false,
                isFullscreenPreview = false,
            )
        }
    }

    fun renameProject(projectId: String, newName: String) {
        val trimmed = newName.trim().ifEmpty { return }
        viewModelScope.launch {
            val target = _uiState.value.projects.firstOrNull { it.id == projectId } ?: return@launch
            val updated = repo.saveProject(target.copy(name = trimmed))
            _uiState.update { st ->
                st.copy(
                    projects = updated,
                    activeProject = if (st.activeProject?.id == projectId) st.activeProject.copy(name = trimmed) else st.activeProject,
                )
            }
        }
    }

    fun duplicateProject(project: MrcutProject) {
        viewModelScope.launch {
            val copy = project.copy(
                id = UUID.randomUUID().toString(),
                name = "${project.name} (Bản sao)",
                createdAtMs = System.currentTimeMillis(),
                updatedAtMs = System.currentTimeMillis(),
            )
            val updated = repo.saveProject(copy)
            _uiState.update { it.copy(projects = updated) }
            refreshProjects()
            showToast("Đã nhân bản dự án")
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            val updated = repo.deleteProject(projectId)
            _uiState.update { it.copy(projects = updated) }
            showToast("Đã xóa dự án")
        }
    }

    fun appendClips(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val newClips = uris.map { uri ->
                persistUriPermission(uri)
                val info = repo.inspectMedia(uri)
                VideoClip(
                    uriString = info.uriString,
                    displayName = info.displayName,
                    sourceDurationMs = info.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = info.durationMs,
                )
            }
            mutateProject { proj ->
                proj.copy(clips = proj.clips + newClips)
            }
            _uiState.value.activeProject?.let { loadFilmstripsForProject(it) }
            showToast("Đã thêm ${newClips.size} clip")
        }
    }

    fun setAudioFromUri(uri: Uri) {
        viewModelScope.launch {
            persistUriPermission(uri)
            val info = repo.inspectMedia(uri)
            val track = AudioTrackItem(
                uriString = info.uriString,
                displayName = info.displayName,
                sourceDurationMs = info.durationMs,
                trimStartMs = 0L,
                trimEndMs = info.durationMs,
            )
            mutateProject { it.copy(audioTrack = track) }
            _uiState.value.activeProject?.let { loadWaveformsForProject(it) }
            showToast("Đã thêm nhạc: ${info.displayName}")
        }
    }

    fun updateAudioVolume(volume: Float) {
        mutateProject(recordHistory = false) { proj ->
            proj.audioTrack?.let { proj.copy(audioTrack = it.copy(volume = volume.coerceIn(0f, 1.5f))) } ?: proj
        }
    }

    fun removeAudioTrack() {
        mutateProject { it.copy(audioTrack = null) }
        showToast("Đã xóa nhạc nền")
    }

    fun updateVoiceoverVolume(volume: Float) {
        mutateProject(recordHistory = false) { proj ->
            proj.voiceoverTrack?.let { proj.copy(voiceoverTrack = it.copy(volume = volume.coerceIn(0f, 1.8f))) } ?: proj
        }
    }

    fun removeVoiceoverTrack() {
        mutateProject { it.copy(voiceoverTrack = null) }
        showToast("Đã xóa track giọng nói")
    }

    fun toggleAutoDucking() {
        mutateProject { it.copy(autoDuckingEnabled = !it.autoDuckingEnabled) }
    }

    fun startVoiceRecording() {
        if (voiceRecorder.start()) {
            _uiState.update { it.copy(isPlaying = true) }
        } else {
            showToast("Không thể mở micro. Hãy cấp quyền ghi âm.")
        }
    }

    fun stopVoiceRecording() {
        _uiState.update { it.copy(isPlaying = false) }
        val saved = voiceRecorder.stopAndSave()
        if (saved == null) {
            showToast("Đoạn ghi âm quá ngắn (< 0.5 giây)")
            return
        }
        val (file, durMs) = saved
        val vo = AudioTrackItem(
            uriString = Uri.fromFile(file).toString(),
            displayName = "Thu âm trực tiếp",
            sourceDurationMs = durMs,
            trimStartMs = 0L,
            trimEndMs = durMs,
            volume = 1.15f,
        )
        mutateProject { it.copy(voiceoverTrack = vo) }
        showToast("Đã lưu ghi âm (${TimelineEngine.formatShortDuration(durMs)}) vào track Giọng nói!")
    }

    fun setClipTransition(clipId: String, transition: TransitionType) {
        mutateProject { proj ->
            TimelineEngine.updateClip(proj, clipId) { it.copy(transitionOut = transition) }
        }
        showToast("Chuyển cảnh: ${transition.label}")
    }

    fun toggleBlurBackground() {
        mutateProject { it.copy(blurBackground = !it.blurBackground) }
    }

    fun applyAnimationToAllSubtitles(animation: TextAnimation) {
        mutateProject { proj ->
            proj.copy(textOverlays = proj.textOverlays.map { it.copy(animation = animation) })
        }
        showToast("Đã áp dụng hiệu ứng '${animation.label}' cho toàn bộ Sub")
    }

    fun exportSrtToUri(uri: Uri) {
        val proj = _uiState.value.activeProject ?: return
        if (proj.textOverlays.isEmpty()) {
            showToast("Chưa có phụ đề nào để xuất .SRT")
            return
        }
        viewModelScope.launch {
            val srtContent = SubtitleEngine.exportSrt(proj.textOverlays)
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(srtContent.toByteArray(Charsets.UTF_8))
                    }
                    true
                }.getOrDefault(false)
            }
            showToast(if (ok) "Đã xuất file phụ đề .SRT thành công!" else "Không thể lưu file .SRT")
        }
    }

    fun setPlayheadMs(ms: Long) {
        val total = _uiState.value.activeProject?.totalDurationMs ?: 0L
        _uiState.update { it.copy(playheadMs = ms.coerceIn(0L, total)) }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        val total = state.activeProject?.totalDurationMs ?: 0L
        if (total <= 0L) return
        val restartFromZero = !state.isPlaying && state.playheadMs >= total - 80L
        _uiState.update {
            it.copy(
                isPlaying = !it.isPlaying,
                playheadMs = if (restartFromZero) 0L else it.playheadMs,
            )
        }
    }

    fun setPlaying(playing: Boolean) {
        _uiState.update { it.copy(isPlaying = playing) }
    }

    fun selectClip(clipId: String?) {
        _uiState.update {
            it.copy(selectedClipId = clipId, selectedTextId = null, selectedImageId = null, selectedStickerId = null)
        }
    }

    fun selectImage(imageId: String?) {
        _uiState.update {
            it.copy(
                selectedImageId = imageId,
                selectedTextId = null,
                selectedStickerId = null,
                activeTool = if (imageId != null) EditorTool.OVERLAY else it.activeTool,
            )
        }
    }

    fun trimClipById(clipId: String, trimStartMs: Long, trimEndMs: Long) {
        mutateProject(recordHistory = false) { proj ->
            TimelineEngine.trimClip(proj, clipId, trimStartMs, trimEndMs)
        }
    }

    fun addImageOverlay(uri: Uri) {
        val proj = _uiState.value.activeProject ?: return
        persistUriPermission(uri)
        val total = proj.totalDurationMs.coerceAtLeast(3000L)
        val start = _uiState.value.playheadMs.coerceIn(0L, (total - 500L).coerceAtLeast(0L))
        val end = (start + 5000L).coerceAtMost(total).coerceAtLeast(start + 500L)
        val item = ImageOverlayItem(
            uriString = uri.toString(),
            startMs = start,
            endMs = end,
        )
        mutateProject { it.copy(imageOverlays = it.imageOverlays + item) }
        _uiState.update { it.copy(selectedImageId = item.id, selectedTextId = null, selectedStickerId = null) }
        showToast("Đã chèn ảnh/logo lên video — kéo để đổi vị trí")
    }

    fun updateImageOverlay(id: String, transform: (ImageOverlayItem) -> ImageOverlayItem) {
        mutateProject(recordHistory = false) { proj ->
            proj.copy(imageOverlays = proj.imageOverlays.map { if (it.id == id) transform(it) else it })
        }
    }

    fun deleteImageOverlay(id: String) {
        mutateProject { proj ->
            proj.copy(imageOverlays = proj.imageOverlays.filterNot { it.id == id })
        }
        _uiState.update { it.copy(selectedImageId = null) }
    }

    fun insertBuiltInSfx(sfx: BuiltInSfx) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val (file, durMs) = withContext(Dispatchers.IO) { SfxGenerator.getOrCreateWav(ctx, sfx) }
            val track = AudioTrackItem(
                uriString = Uri.fromFile(file).toString(),
                displayName = "SFX ${sfx.emoji} ${sfx.label}",
                sourceDurationMs = durMs,
                startOnTimelineMs = _uiState.value.playheadMs,
                trimStartMs = 0L,
                trimEndMs = durMs,
                volume = 1.1f,
            )
            mutateProject { it.copy(voiceoverTrack = track) }
            _uiState.value.activeProject?.let { loadWaveformsForProject(it) }
            showToast("Đã chèn hiệu ứng ${sfx.emoji} ${sfx.label} tại ${TimelineEngine.formatTimecode(track.startOnTimelineMs)}")
        }
    }

    fun toggleKaraokeAllSubtitles(enabled: Boolean) {
        mutateProject { proj ->
            proj.copy(textOverlays = proj.textOverlays.map { it.copy(karaokeEnabled = enabled) })
        }
        showToast(if (enabled) "Đã bật Sub Karaoke nổi bật từng từ!" else "Đã tắt Sub Karaoke")
    }

    fun captureCoverAtPlayhead() {
        val proj = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val saved = CoverExporter.saveCoverAtPlayhead(getApplication(), proj, _uiState.value.playheadMs)
            showToast(if (saved != null) "Đã lưu Ảnh bìa HD tại $saved" else "Không thể chụp ảnh bìa")
        }
    }

    fun generateSocialCopy() {
        val proj = _uiState.value.activeProject ?: return
        val texts = proj.textOverlays.sortedBy { it.startMs }.map { it.text }
        if (texts.isEmpty()) {
            showToast("Hãy tạo phụ đề trước để AI viết Tiêu đề & Hashtag")
            return
        }
        viewModelScope.launch {
            val st = _uiState.value
            _uiState.update { it.copy(voiceBusyText = "AI đang viết Tiêu đề & Hashtag…") }
            runCatching {
                TranslatorEngine.generateSocialCopy(
                    subtitles = texts,
                    engine = st.translateEngine,
                    apiKey = effectiveTranslateKey(st),
                    modelOverride = st.selectedTranslateModel,
                )
            }.onSuccess { copy ->
                _uiState.update { it.copy(voiceBusyText = null, socialCopyResult = copy) }
            }.onFailure { err ->
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast(err.localizedMessage ?: "Không thể gợi ý tiêu đề")
            }
        }
    }

    fun dismissSocialCopy() {
        _uiState.update { it.copy(socialCopyResult = null) }
    }

    private fun loadWaveformsForProject(project: MrcutProject) {
        val ctx = getApplication<Application>()
        project.audioTrack?.let { bgm ->
            viewModelScope.launch {
                val bars = WaveformExtractor.extractBars(ctx, bgm.uriString, 72)
                _uiState.update { it.copy(bgmWaveform = bars) }
            }
        } ?: _uiState.update { it.copy(bgmWaveform = emptyList()) }

        project.voiceoverTrack?.let { vo ->
            viewModelScope.launch {
                val bars = WaveformExtractor.extractBars(ctx, vo.uriString, 72)
                _uiState.update { it.copy(voiceoverWaveform = bars) }
            }
        } ?: _uiState.update { it.copy(voiceoverWaveform = emptyList()) }
    }

    fun selectText(textId: String?) {
        _uiState.update {
            it.copy(
                selectedTextId = textId,
                selectedStickerId = null,
                activeTool = if (textId != null) EditorTool.TEXT else it.activeTool,
            )
        }
    }

    fun selectSticker(stickerId: String?) {
        _uiState.update {
            it.copy(
                selectedStickerId = stickerId,
                selectedTextId = null,
                activeTool = if (stickerId != null) EditorTool.STICKER else it.activeTool,
            )
        }
    }

    fun setActiveTool(tool: EditorTool) {
        _uiState.update {
            it.copy(activeTool = if (it.activeTool == tool) EditorTool.NONE else tool)
        }
    }

    fun setZoom(pxPerSec: Float) {
        _uiState.update { it.copy(zoomPxPerSec = pxPerSec.coerceIn(24f, 140f)) }
    }

    fun toggleFullscreenPreview() {
        _uiState.update { it.copy(isFullscreenPreview = !it.isFullscreenPreview) }
    }

    // --- Clip Editing Operations ---

    fun splitAtPlayhead() {
        val proj = _uiState.value.activeProject ?: return
        val split = TimelineEngine.splitAtPlayhead(proj, _uiState.value.playheadMs)
        if (split == null) {
            showToast("Đưa đầu phát vào giữa clip để tách")
            return
        }
        commitProject(split)
        loadFilmstripsForProject(split)
        showToast("Đã tách clip")
    }

    fun trimSelectedClip(trimStartMs: Long, trimEndMs: Long) {
        val clipId = currentClipId() ?: return
        mutateProject(recordHistory = false) { proj ->
            TimelineEngine.trimClip(proj, clipId, trimStartMs, trimEndMs)
        }
    }

    fun setSelectedClipSpeed(speed: Float) {
        val clipId = currentClipId() ?: return
        mutateProject { proj ->
            TimelineEngine.updateClip(proj, clipId) { it.copy(speed = speed.coerceIn(0.25f, 4.0f)) }
        }
    }

    fun setSelectedClipVolume(volume: Float) {
        val clipId = currentClipId() ?: return
        mutateProject(recordHistory = false) { proj ->
            TimelineEngine.updateClip(proj, clipId) {
                it.copy(volume = volume.coerceIn(0f, 2.0f), isMuted = volume <= 0.01f)
            }
        }
    }

    fun toggleSelectedClipMute() {
        val clipId = currentClipId() ?: return
        mutateProject { proj ->
            TimelineEngine.updateClip(proj, clipId) { it.copy(isMuted = !it.isMuted) }
        }
    }

    fun rotateSelectedClip() {
        val clipId = currentClipId() ?: return
        mutateProject { proj ->
            TimelineEngine.updateClip(proj, clipId) {
                it.copy(rotationDegrees = (it.rotationDegrees + 90) % 360)
            }
        }
    }

    fun flipSelectedClip() {
        val clipId = currentClipId() ?: return
        mutateProject { proj ->
            TimelineEngine.updateClip(proj, clipId) { it.copy(flipHorizontal = !it.flipHorizontal) }
        }
    }

    fun duplicateSelectedClip() {
        val clipId = currentClipId() ?: return
        mutateProject { proj -> TimelineEngine.duplicateClip(proj, clipId) }
        _uiState.value.activeProject?.let { loadFilmstripsForProject(it) }
        showToast("Đã nhân bản clip")
    }

    fun moveSelectedClip(delta: Int) {
        val clipId = currentClipId() ?: return
        mutateProject { proj -> TimelineEngine.moveClip(proj, clipId, delta) }
    }

    fun deleteSelectedClip() {
        val proj = _uiState.value.activeProject ?: return
        val clipId = currentClipId() ?: return
        if (proj.clips.size <= 1) {
            showToast("Cần giữ lại ít nhất 1 clip")
            return
        }
        val updated = TimelineEngine.deleteClip(proj, clipId)
        commitProject(updated)
        _uiState.update {
            it.copy(
                selectedClipId = updated.clips.firstOrNull()?.id,
                playheadMs = it.playheadMs.coerceAtMost(updated.totalDurationMs),
            )
        }
        showToast("Đã xóa clip")
    }

    // --- Filter & Adjustments ---

    fun setSelectedClipFilter(filter: FilterPreset) {
        val clipId = currentClipId() ?: return
        mutateProject { proj ->
            TimelineEngine.updateClip(proj, clipId) { it.copy(filter = filter) }
        }
    }

    fun setSelectedClipFilterIntensity(intensity: Float) {
        val clipId = currentClipId() ?: return
        mutateProject(recordHistory = false) { proj ->
            TimelineEngine.updateClip(proj, clipId) { it.copy(filterIntensity = intensity.coerceIn(0f, 1f)) }
        }
    }

    fun setSelectedClipAdjustments(brightness: Float? = null, contrast: Float? = null, saturation: Float? = null) {
        val clipId = currentClipId() ?: return
        mutateProject(recordHistory = false) { proj ->
            TimelineEngine.updateClip(proj, clipId) { c ->
                c.copy(
                    brightness = brightness?.coerceIn(-0.5f, 0.5f) ?: c.brightness,
                    contrast = contrast?.coerceIn(-0.5f, 0.5f) ?: c.contrast,
                    saturation = saturation?.coerceIn(-1.0f, 1.0f) ?: c.saturation,
                )
            }
        }
    }

    fun resetSelectedClipAdjustments() {
        val clipId = currentClipId() ?: return
        mutateProject { proj ->
            TimelineEngine.updateClip(proj, clipId) {
                it.copy(brightness = 0f, contrast = 0f, saturation = 0f, filter = FilterPreset.NONE)
            }
        }
    }

    fun setAspectRatio(ratio: AspectRatioPreset) {
        mutateProject { it.copy(aspectRatio = ratio) }
    }

    // --- Text & Stickers ---

    fun addTextOverlay(text: String, style: TextStylePreset = TextStylePreset.CLASSIC_OUTLINE) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val proj = _uiState.value.activeProject ?: return
        val (updated, item) = TimelineEngine.addTextOverlay(proj, clean, _uiState.value.playheadMs, style)
        commitProject(updated)
        _uiState.update { it.copy(selectedTextId = item.id, selectedStickerId = null) }
    }

    fun updateTextOverlay(id: String, transform: (TextOverlayItem) -> TextOverlayItem) {
        mutateProject(recordHistory = false) { proj ->
            TimelineEngine.updateTextOverlay(proj, id, transform)
        }
    }

    fun deleteTextOverlay(id: String) {
        mutateProject { proj -> TimelineEngine.deleteTextOverlay(proj, id) }
        _uiState.update { it.copy(selectedTextId = null) }
    }

    fun addStickerOverlay(emoji: String) {
        val proj = _uiState.value.activeProject ?: return
        val (updated, item) = TimelineEngine.addStickerOverlay(proj, emoji, _uiState.value.playheadMs)
        commitProject(updated)
        _uiState.update { it.copy(selectedStickerId = item.id, selectedTextId = null) }
    }

    fun updateStickerOverlay(id: String, transform: (StickerOverlayItem) -> StickerOverlayItem) {
        mutateProject(recordHistory = false) { proj ->
            TimelineEngine.updateStickerOverlay(proj, id, transform)
        }
    }

    fun deleteStickerOverlay(id: String) {
        mutateProject { proj -> TimelineEngine.deleteStickerOverlay(proj, id) }
        _uiState.update { it.copy(selectedStickerId = null) }
    }

    // --- Undo / Redo ---

    fun undo() {
        val current = _uiState.value.activeProject ?: return
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeLast()
        redoStack.addLast(current)
        _uiState.update {
            it.copy(
                activeProject = prev,
                playheadMs = it.playheadMs.coerceAtMost(prev.totalDurationMs),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        saveActiveProject()
    }

    fun redo() {
        val current = _uiState.value.activeProject ?: return
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        undoStack.addLast(current)
        _uiState.update {
            it.copy(
                activeProject = next,
                playheadMs = it.playheadMs.coerceAtMost(next.totalDurationMs),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        saveActiveProject()
    }

    // --- Export ---

    fun openExportSheet() {
        saveActiveProject()
        _uiState.update { it.copy(showExportSheet = true, isPlaying = false) }
    }

    fun closeExportSheet() {
        if (exportState.value !is ExportState.Running) {
            exporter.reset()
            _uiState.update { it.copy(showExportSheet = false) }
        }
    }

    fun updateExportConfig(config: ExportConfig) {
        _uiState.update { it.copy(exportConfig = config) }
    }

    fun startExport() {
        val proj = _uiState.value.activeProject ?: return
        exporter.startExport(proj, _uiState.value.exportConfig)
    }

    fun cancelExport() {
        exporter.cancel()
    }

    // --- BongAI Voice (VieNeu Nano + Clone + System TTS) & Subtitle/Translation ---

    fun refreshVoiceState() {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val voices = withContext(Dispatchers.IO) {
                runCatching { VieNeuNano.listVoices(ctx) }.getOrDefault(emptyList())
            }
            val hasSynth = NanoModels.hasSynth(ctx)
            val hasClone = NanoModels.hasClone(ctx)
            val hasCloned = VieNeuNano.hasClonedVoice(ctx)
            val diskMb = NanoModels.diskMb(ctx)
            val hasWhisperTiny = WhisperModels.isReady(ctx, WhisperModelTier.TINY)
            val hasWhisperBase = WhisperModels.isReady(ctx, WhisperModelTier.BASE)
            val savedKey = prefs.getString("cloud_asr_key", "").orEmpty()
            val savedProv = runCatching {
                CloudAsrProvider.valueOf(prefs.getString("cloud_asr_provider", "GROQ") ?: "GROQ")
            }.getOrDefault(CloudAsrProvider.GROQ)
            val savedTier = runCatching {
                WhisperModelTier.valueOf(prefs.getString("whisper_tier", "BASE") ?: "BASE")
            }.getOrDefault(WhisperModelTier.BASE)
            val savedTransEngine = runCatching {
                TranslateEngineMode.valueOf(prefs.getString("trans_engine", "GOOGLE_GTX") ?: "GOOGLE_GTX")
            }.getOrDefault(TranslateEngineMode.GOOGLE_GTX)
            val savedTransKey = prefs.getString("trans_api_key", "").orEmpty()
            val savedTone = runCatching {
                TranslateTone.valueOf(prefs.getString("trans_tone", "VLOG") ?: "VLOG")
            }.getOrDefault(TranslateTone.VLOG)
            val savedGlossary = prefs.getString("trans_glossary", "").orEmpty()
            val savedAsrModel = prefs.getString("asr_model_${savedProv.name}", "").orEmpty()
            val savedTransModel = prefs.getString("trans_model_${savedTransEngine.name}", "").orEmpty()
            _uiState.update { st ->
                val defaultVoice = when {
                    hasCloned && st.selectedNanoVoiceId == VieNeuNano.CLONED_ID -> VieNeuNano.CLONED_ID
                    voices.any { it.id == st.selectedNanoVoiceId } -> st.selectedNanoVoiceId
                    else -> voices.firstOrNull()?.id ?: "Minh Quân"
                }
                st.copy(
                    nanoVoices = voices,
                    selectedNanoVoiceId = defaultVoice,
                    hasNanoSynth = hasSynth,
                    hasNanoClone = hasClone,
                    hasClonedVoice = hasCloned,
                    nanoDiskMb = diskMb,
                    whisperTier = savedTier,
                    hasWhisperTiny = hasWhisperTiny,
                    hasWhisperBase = hasWhisperBase,
                    cloudAsrApiKey = if (st.cloudAsrApiKey.isEmpty()) savedKey else st.cloudAsrApiKey,
                    cloudAsrProvider = savedProv,
                    selectedAsrModel = savedAsrModel.ifEmpty { savedProv.model },
                    translateEngine = savedTransEngine,
                    translateApiKey = if (st.translateApiKey.isEmpty()) savedTransKey else st.translateApiKey,
                    selectedTranslateModel = savedTransModel.ifEmpty { defaultTranslateModelFor(savedTransEngine) },
                    translateTone = savedTone,
                    translateGlossary = if (st.translateGlossary.isEmpty()) savedGlossary else st.translateGlossary,
                    voiceEngine = if (!hasSynth && st.voiceEngine == VoiceEngineMode.VIENEU_NANO) {
                        VoiceEngineMode.SYSTEM_TTS
                    } else {
                        st.voiceEngine
                    },
                )
            }
            // Silently auto-refresh latest models if an API key is already saved
            if (savedKey.length >= 20) refreshCloudAsrModels(silent = true)
            if (savedTransEngine != TranslateEngineMode.GOOGLE_GTX && effectiveTranslateKey(_uiState.value).length >= 20) {
                refreshTranslateModels(silent = true)
            }
        }
    }

    fun setVoiceEngine(mode: VoiceEngineMode) {
        _uiState.update { it.copy(voiceEngine = mode) }
    }

    fun setSelectedNanoVoice(id: String) {
        _uiState.update { it.copy(selectedNanoVoiceId = id) }
    }

    fun setVoiceSpeed(speed: Float) {
        _uiState.update { it.copy(voiceSpeed = speed.coerceIn(0.6f, 1.8f)) }
    }

    fun setTranslateSource(lang: TranslateLang) {
        _uiState.update { it.copy(translateSource = lang) }
    }

    fun setTranslateTarget(lang: TranslateLang) {
        _uiState.update { it.copy(translateTarget = lang) }
    }

    fun setBilingualSub(enabled: Boolean) {
        _uiState.update { it.copy(bilingualSub = enabled) }
    }

    // --- v1.3.0 Auto-Sub, Auto-Translate & 1-Tap Auto-Dubbing ---

    fun setAutoSubMode(mode: AutoSubMode) {
        _uiState.update { it.copy(autoSubMode = mode) }
    }

    fun setWhisperTier(tier: WhisperModelTier) {
        prefs.edit().putString("whisper_tier", tier.name).apply()
        _uiState.update { it.copy(whisperTier = tier) }
    }

    fun setTranslateEngine(engine: TranslateEngineMode) {
        prefs.edit().putString("trans_engine", engine.name).apply()
        val saved = prefs.getString("trans_model_${engine.name}", "").orEmpty()
        _uiState.update {
            it.copy(
                translateEngine = engine,
                selectedTranslateModel = saved.ifEmpty { defaultTranslateModelFor(engine) },
                availableTranslateModels = emptyList(),
            )
        }
        if (engine != TranslateEngineMode.GOOGLE_GTX && effectiveTranslateKey(_uiState.value).length >= 20) {
            refreshTranslateModels(silent = true)
        }
    }

    fun setTranslateApiKey(key: String) {
        prefs.edit().putString("trans_api_key", key.trim()).apply()
        _uiState.update { it.copy(translateApiKey = key) }
        if (key.trim().length >= 20 && _uiState.value.translateEngine != TranslateEngineMode.GOOGLE_GTX) {
            transModelFetchJob?.cancel()
            transModelFetchJob = viewModelScope.launch {
                kotlinx.coroutines.delay(650L)
                refreshTranslateModels(silent = false)
            }
        }
    }

    fun setSelectedAsrModel(model: String) {
        val prov = _uiState.value.cloudAsrProvider
        prefs.edit().putString("asr_model_${prov.name}", model).apply()
        _uiState.update { it.copy(selectedAsrModel = model) }
    }

    fun setSelectedTranslateModel(model: String) {
        val eng = _uiState.value.translateEngine
        prefs.edit().putString("trans_model_${eng.name}", model).apply()
        _uiState.update { it.copy(selectedTranslateModel = model) }
    }

    fun refreshCloudAsrModels(silent: Boolean = false) {
        val st = _uiState.value
        val key = st.cloudAsrApiKey.trim()
        if (key.isEmpty()) {
            if (!silent) showToast("Nhập API Key trước để tải model mới nhất")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingModels = true) }
            val baseUrl = if (st.cloudAsrProvider == CloudAsrProvider.GROQ) {
                "https://api.groq.com/openai/v1"
            } else {
                "https://api.openai.com/v1"
            }
            runCatching {
                ModelCatalogClient.fetchOpenAiCompatModels(baseUrl, key)
            }.onSuccess { fetched ->
                val asrs = fetched.asrModels.ifEmpty { listOf(st.cloudAsrProvider.model) }
                val newest = asrs.first()
                prefs.edit().putString("asr_model_${st.cloudAsrProvider.name}", newest).apply()
                _uiState.update { cur ->
                    val alsoUpdateTrans = (cur.translateEngine == TranslateEngineMode.GROQ_LLM && cur.cloudAsrProvider == CloudAsrProvider.GROQ) ||
                        (cur.translateEngine == TranslateEngineMode.OPENAI_LLM && cur.cloudAsrProvider == CloudAsrProvider.OPENAI)
                    val newTransList = if (alsoUpdateTrans && fetched.llmModels.isNotEmpty()) fetched.llmModels else cur.availableTranslateModels
                    val newTransSel = if (alsoUpdateTrans && fetched.llmModels.isNotEmpty()) {
                        prefs.edit().putString("trans_model_${cur.translateEngine.name}", fetched.llmModels.first()).apply()
                        fetched.llmModels.first()
                    } else cur.selectedTranslateModel
                    cur.copy(
                        availableAsrModels = asrs,
                        selectedAsrModel = newest,
                        availableTranslateModels = newTransList,
                        selectedTranslateModel = newTransSel,
                        isRefreshingModels = false,
                    )
                }
                if (!silent) showToast("Đã cập nhật ${asrs.size} model ASR mới nhất (${asrs.first()})")
            }.onFailure { err ->
                _uiState.update { it.copy(isRefreshingModels = false) }
                if (!silent) showToast(err.localizedMessage ?: "Không tải được danh sách model")
            }
        }
    }

    fun refreshTranslateModels(silent: Boolean = false) {
        val st = _uiState.value
        val eng = st.translateEngine
        if (eng == TranslateEngineMode.GOOGLE_GTX) return
        val key = effectiveTranslateKey(st).trim()
        if (key.isEmpty()) {
            if (!silent) showToast("Nhập API Key để tải model dịch mới nhất")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingModels = true) }
            runCatching {
                when (eng) {
                    TranslateEngineMode.GEMINI -> ModelCatalogClient.fetchGeminiModels(key)
                    TranslateEngineMode.GROQ_LLM -> ModelCatalogClient.fetchOpenAiCompatModels("https://api.groq.com/openai/v1", key).llmModels
                    TranslateEngineMode.OPENAI_LLM -> ModelCatalogClient.fetchOpenAiCompatModels("https://api.openai.com/v1", key).llmModels
                    TranslateEngineMode.GOOGLE_GTX -> emptyList()
                }
            }.onSuccess { models ->
                val list = models.ifEmpty { listOf(defaultTranslateModelFor(eng)) }
                val newest = list.first()
                prefs.edit().putString("trans_model_${eng.name}", newest).apply()
                _uiState.update {
                    it.copy(
                        availableTranslateModels = list,
                        selectedTranslateModel = newest,
                        isRefreshingModels = false,
                    )
                }
                if (!silent) showToast("Đã cập nhật ${list.size} model mới nhất ($newest)")
            }.onFailure { err ->
                _uiState.update { it.copy(isRefreshingModels = false) }
                if (!silent) showToast(err.localizedMessage ?: "Không tải được danh sách model")
            }
        }
    }

    private fun defaultTranslateModelFor(engine: TranslateEngineMode): String = when (engine) {
        TranslateEngineMode.GEMINI -> "gemini-2.5-flash"
        TranslateEngineMode.GROQ_LLM -> "llama-3.3-70b-versatile"
        TranslateEngineMode.OPENAI_LLM -> "gpt-4o-mini"
        TranslateEngineMode.GOOGLE_GTX -> ""
    }

    fun setTranslateTone(tone: TranslateTone) {
        prefs.edit().putString("trans_tone", tone.name).apply()
        _uiState.update { it.copy(translateTone = tone) }
    }

    fun setTranslateGlossary(glossary: String) {
        prefs.edit().putString("trans_glossary", glossary).apply()
        _uiState.update { it.copy(translateGlossary = glossary) }
    }

    private fun effectiveTranslateKey(st: EditorUiState): String {
        if (st.translateApiKey.isNotBlank()) return st.translateApiKey
        // Reuse Groq/OpenAI ASR key if matching engine
        if (st.translateEngine == TranslateEngineMode.GROQ_LLM && st.cloudAsrProvider == CloudAsrProvider.GROQ) {
            return st.cloudAsrApiKey
        }
        if (st.translateEngine == TranslateEngineMode.OPENAI_LLM && st.cloudAsrProvider == CloudAsrProvider.OPENAI) {
            return st.cloudAsrApiKey
        }
        return ""
    }

    fun setCloudAsrProvider(provider: CloudAsrProvider) {
        prefs.edit().putString("cloud_asr_provider", provider.name).apply()
        val saved = prefs.getString("asr_model_${provider.name}", "").orEmpty()
        _uiState.update {
            it.copy(
                cloudAsrProvider = provider,
                selectedAsrModel = saved.ifEmpty { provider.model },
                availableAsrModels = emptyList(),
            )
        }
        if (_uiState.value.cloudAsrApiKey.trim().length >= 20) {
            refreshCloudAsrModels(silent = true)
        }
    }

    fun setCloudAsrApiKey(key: String) {
        prefs.edit().putString("cloud_asr_key", key.trim()).apply()
        _uiState.update { it.copy(cloudAsrApiKey = key) }
        if (key.trim().length >= 20) {
            asrModelFetchJob?.cancel()
            asrModelFetchJob = viewModelScope.launch {
                kotlinx.coroutines.delay(650L)
                refreshCloudAsrModels(silent = false)
            }
        }
    }

    fun setAutoTranslateAfterSub(enabled: Boolean) {
        _uiState.update { it.copy(autoTranslateAfterSub = enabled) }
    }

    fun setAutoDubAfterSub(enabled: Boolean) {
        _uiState.update { it.copy(autoDubAfterSub = enabled) }
    }

    fun setSelectedSubPreset(preset: SubtitlePreset) {
        _uiState.update { it.copy(selectedSubPreset = preset) }
    }

    fun downloadWhisperOffline() {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val tier = _uiState.value.whisperTier
            runCatching {
                WhisperModels.download(ctx, tier)
            }.onSuccess {
                refreshVoiceState()
                showToast("Đã tải xong Whisper ${tier.name} Offline (~${tier.approxMb} MB)!")
            }.onFailure { err ->
                showToast("Lỗi tải Whisper: ${err.localizedMessage}")
            }
        }
    }

    fun applySubtitlePreset(preset: SubtitlePreset) {
        _uiState.update { it.copy(selectedSubPreset = preset) }
        val proj = _uiState.value.activeProject ?: return
        if (proj.textOverlays.isEmpty()) {
            showToast("Đã chọn mẫu '${preset.label}' cho phụ đề mới")
            return
        }
        mutateProject { p ->
            p.copy(
                textOverlays = p.textOverlays.map {
                    it.copy(
                        style = preset.style,
                        animation = preset.animation,
                        fontSizeSp = preset.fontSizeSp,
                        yFraction = preset.yFraction,
                    )
                }
            )
        }
        showToast("Đã áp dụng mẫu '${preset.label}' cho toàn bộ Sub!")
    }

    fun findAndReplaceSubtitles(find: String, replace: String) {
        val proj = _uiState.value.activeProject ?: return
        if (find.isEmpty()) {
            showToast("Nhập từ cần tìm")
            return
        }
        val (updated, count) = SubtitleEngine.findAndReplace(proj.textOverlays, find, replace)
        if (count == 0) {
            showToast("Không tìm thấy '$find' trong phụ đề")
            return
        }
        mutateProject { it.copy(textOverlays = updated) }
        showToast("Đã thay thế trên $count dòng phụ đề")
    }

    fun runAutoSubPipeline() {
        val proj = _uiState.value.activeProject ?: return
        if (proj.clips.isEmpty()) {
            showToast("Chưa có clip video nào")
            return
        }
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val st = _uiState.value
            _uiState.update { it.copy(voiceBusyText = "Bước 1/3: Đang tách âm thanh từ video…") }
            runCatching {
                val extracted = VideoAudioExtractor.extractTimelineAudio(ctx, proj)
                try {
                    val rawCues: List<SubtitleCue> = when (st.autoSubMode) {
                        AutoSubMode.WHISPER_OFFLINE -> {
                            AutoSubEngine.transcribeOfflineWhisper(
                                ctx = ctx,
                                pcm16k = extracted.pcm16k,
                                sourceLang = st.translateSource,
                                tier = st.whisperTier,
                            ) { msg ->
                                _uiState.update { it.copy(voiceBusyText = msg) }
                            }
                        }
                        AutoSubMode.GEMINI_AUDIO -> {
                            val gemKey = st.translateApiKey.trim().ifEmpty { st.cloudAsrApiKey.trim() }
                            val gemModel = if (st.translateEngine == TranslateEngineMode.GEMINI && st.selectedTranslateModel.isNotBlank()) {
                                st.selectedTranslateModel
                            } else {
                                "gemini-2.5-flash"
                            }
                            _uiState.update { it.copy(voiceBusyText = "Gemini Audio ($gemModel) đang nghe video…") }
                            AutoSubEngine.transcribeGeminiAudio(
                                wavFile = extracted.wavFile,
                                apiKey = gemKey,
                                model = gemModel,
                                sourceLang = st.translateSource,
                            )
                        }
                        AutoSubMode.CLOUD_API -> {
                            _uiState.update { it.copy(voiceBusyText = "Đang nhận diện giọng nói (${st.cloudAsrProvider.label})…") }
                            AutoSubEngine.transcribeCloudApi(
                                wavFile = extracted.wavFile,
                                provider = st.cloudAsrProvider,
                                apiKey = st.cloudAsrApiKey,
                                sourceLang = st.translateSource,
                                modelOverride = st.selectedAsrModel,
                            )
                        }
                    }

                    if (rawCues.isEmpty()) {
                        throw IllegalStateException("Không phát hiện lời thoại trong video.")
                    }

                    // Refine timing & split overly long speech segments first
                    val refinedRaw = SubtitleEngine.refineSubtitles(rawCues, maxCharsPerLine = 32)

                    // Step 2: Optional Context-Aware AI Translation + Smart Line-Break
                    val spokenForDub: List<SubtitleCue>
                    val displayCues: List<SubtitleCue>

                    if (st.autoTranslateAfterSub) {
                        _uiState.update {
                            it.copy(voiceBusyText = "Bước 2/3: Đang dịch ${refinedRaw.size} câu (${st.translateEngine.label})…")
                        }
                        val origTexts = refinedRaw.map { it.text.replace('\n', ' ') }
                        val durations = refinedRaw.map { (it.endMs - it.startMs).coerceAtLeast(500L) }
                        val translated = TranslatorEngine.translateLines(
                            lines = origTexts,
                            sourceLang = st.translateSource,
                            targetLang = st.translateTarget,
                            engine = st.translateEngine,
                            apiKey = effectiveTranslateKey(st),
                            tone = st.translateTone,
                            glossaryRaw = st.translateGlossary,
                            durationsMs = durations,
                            modelOverride = st.selectedTranslateModel,
                        )
                        spokenForDub = refinedRaw.mapIndexed { idx, c ->
                            c.copy(text = translated.getOrElse(idx) { c.text })
                        }
                        displayCues = refinedRaw.mapIndexed { idx, c ->
                            val tr = translated.getOrElse(idx) { c.text }
                            val wrapped = if (st.bilingualSub) {
                                "${SubtitleEngine.wrapSubtitleText(c.text.replace('\n', ' '), 32)}\n${SubtitleEngine.wrapSubtitleText(tr, 32)}"
                            } else {
                                SubtitleEngine.wrapSubtitleText(tr, 32)
                            }
                            c.copy(text = wrapped)
                        }
                    } else {
                        spokenForDub = refinedRaw
                        displayCues = refinedRaw
                    }

                    val preset = st.selectedSubPreset
                    val newOverlays = SubtitleEngine.cuesToTextOverlays(
                        cues = displayCues,
                        style = preset.style,
                        animation = preset.animation,
                        fontSizeSp = preset.fontSizeSp,
                        yFraction = preset.yFraction,
                    )

                    // Step 3: Optional 1-Tap Auto-Dubbing (lower original video audio to 10% + synthesize timed voiceover)
                    var dubbedAudio: AudioTrackItem? = null
                    if (st.autoDubAfterSub) {
                        _uiState.update { it.copy(voiceBusyText = "Bước 3/3: Đang lồng tiếng AI khớp từng câu…") }
                        val (dubFile, dubDur) = VoiceoverSynthesizer.synthesizeTimedCues(
                            context = ctx,
                            cues = spokenForDub,
                            totalVideoDurationMs = proj.totalDurationMs,
                            engine = st.voiceEngine,
                            nanoVoiceId = st.selectedNanoVoiceId,
                            baseRate = st.voiceSpeed,
                            localeTag = st.translateTarget.ttsLocale,
                            onProgress = { msg -> _uiState.update { it.copy(voiceBusyText = msg) } },
                        )
                        val voiceLabel = if (st.voiceEngine == VoiceEngineMode.VIENEU_NANO && st.hasNanoSynth) {
                            st.nanoVoices.firstOrNull { it.id == st.selectedNanoVoiceId }?.name ?: "VieNeu AI"
                        } else {
                            "Giọng máy"
                        }
                        dubbedAudio = AudioTrackItem(
                            uriString = Uri.fromFile(dubFile).toString(),
                            displayName = "Auto Dub ($voiceLabel)",
                            sourceDurationMs = dubDur,
                            trimStartMs = 0L,
                            trimEndMs = dubDur,
                            volume = 1.15f,
                        )
                    }

                    mutateProject { current ->
                        val updatedClips = if (dubbedAudio != null) {
                            current.clips.map { it.copy(volume = 0.10f) }
                        } else {
                            current.clips
                        }
                        current.copy(
                            clips = updatedClips,
                            textOverlays = current.textOverlays + newOverlays,
                            voiceoverTrack = dubbedAudio ?: current.voiceoverTrack,
                        )
                    }
                    newOverlays.size to (dubbedAudio != null)
                } finally {
                    runCatching { extracted.wavFile.delete() }
                }
            }.onSuccess { (count, dubbed) ->
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast(
                    if (dubbed) "Hoàn tất Auto Sub ($count câu) + Auto Dịch + Lồng tiếng AI!"
                    else "Hoàn tất Auto Sub: đã chèn $count câu phụ đề khớp video!",
                )
            }.onFailure { err ->
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast(err.localizedMessage ?: "Auto Sub thất bại")
            }
        }
    }

    fun downloadNanoSynth() {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            runCatching {
                NanoModels.download(ctx, NanoModels.SYNTH_FILES, "Tải VieNeu Offline")
            }.onSuccess {
                refreshVoiceState()
                _uiState.update { it.copy(voiceEngine = VoiceEngineMode.VIENEU_NANO) }
                showToast("Đã tải xong gói đọc VieNeu Offline!")
            }.onFailure { err ->
                showToast("Lỗi tải model: ${err.localizedMessage}")
            }
        }
    }

    fun downloadNanoClone() {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            runCatching {
                NanoModels.download(ctx, NanoModels.CLONE_FILES, "Tải gói Clone giọng")
            }.onSuccess {
                refreshVoiceState()
                showToast("Đã tải xong gói Clone giọng!")
            }.onFailure { err ->
                showToast("Lỗi tải gói clone: ${err.localizedMessage}")
            }
        }
    }

    fun cloneVoiceFromUri(uri: Uri) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            _uiState.update { it.copy(voiceBusyText = "Đang chuẩn bị clone giọng…") }
            runCatching {
                VieNeuNano.cloneFromUri(ctx, uri) { stage ->
                    _uiState.update { it.copy(voiceBusyText = stage) }
                }
            }.onSuccess { summary ->
                refreshVoiceState()
                _uiState.update {
                    it.copy(
                        voiceBusyText = null,
                        voiceEngine = VoiceEngineMode.VIENEU_NANO,
                        selectedNanoVoiceId = summary.id,
                    )
                }
                showToast("Clone giọng thành công! Đã chọn ${summary.name}")
            }.onFailure { err ->
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast(err.localizedMessage ?: "Không thể clone giọng")
            }
        }
    }

    fun generateVoiceover(
        script: String,
        alsoInsertSubtitles: Boolean,
        subtitleStyle: TextStylePreset = TextStylePreset.DARK_PILL,
    ) {
        val lines = SubtitleEngine.splitScriptIntoLines(script, maxCharsPerLine = 95)
        if (lines.isEmpty()) {
            showToast("Hãy nhập nội dung cần đọc")
            return
        }
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val st = _uiState.value
            _uiState.update { it.copy(voiceBusyText = "Đang khởi tạo giọng đọc…") }
            runCatching {
                VoiceoverSynthesizer.synthesizeLines(
                    context = ctx,
                    lines = lines,
                    engine = st.voiceEngine,
                    nanoVoiceId = st.selectedNanoVoiceId,
                    rate = st.voiceSpeed,
                    localeTag = st.translateTarget.ttsLocale,
                    onProgress = { msg -> _uiState.update { it.copy(voiceBusyText = msg) } },
                )
            }.onSuccess { result ->
                val audioUri = Uri.fromFile(result.audioFile)
                val voiceLabel = if (st.voiceEngine == VoiceEngineMode.VIENEU_NANO) {
                    st.nanoVoices.firstOrNull { it.id == st.selectedNanoVoiceId }?.name ?: "VieNeu AI"
                } else {
                    "Giọng máy"
                }
                val newVo = AudioTrackItem(
                    uriString = audioUri.toString(),
                    displayName = "Giọng AI ($voiceLabel)",
                    sourceDurationMs = result.totalDurationMs,
                    trimStartMs = 0L,
                    trimEndMs = result.totalDurationMs,
                    volume = 1.1f,
                )
                mutateProject { proj ->
                    val newTexts = if (alsoInsertSubtitles) {
                        val cues = result.cues.map {
                            com.mrcut.editor.engine.SubtitleCue(it.text, it.startMs, it.endMs)
                        }
                        proj.textOverlays + SubtitleEngine.cuesToTextOverlays(cues, style = subtitleStyle)
                    } else {
                        proj.textOverlays
                    }
                    proj.copy(voiceoverTrack = newVo, textOverlays = newTexts)
                }
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast(
                    if (alsoInsertSubtitles) "Đã tạo giọng đọc + chèn ${result.cues.size} dòng sub khớp thời gian!"
                    else "Đã tạo giọng đọc ($voiceLabel) và ghép vào video!",
                )
            }.onFailure { err ->
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast(err.localizedMessage ?: "Không thể tạo giọng đọc")
            }
        }
    }

    fun importSrtFromUri(uri: Uri, style: TextStylePreset = TextStylePreset.DARK_PILL) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
            }
            if (raw.isNullOrBlank()) {
                showToast("Không đọc được file phụ đề .srt")
                return@launch
            }
            val cues = SubtitleEngine.parseSrt(raw)
            if (cues.isEmpty()) {
                showToast("File .srt không hợp lệ hoặc không có mốc thời gian")
                return@launch
            }
            val overlays = SubtitleEngine.cuesToTextOverlays(cues, style = style)
            mutateProject { proj -> proj.copy(textOverlays = proj.textOverlays + overlays) }
            showToast("Đã chèn ${overlays.size} dòng phụ đề từ file .srt")
        }
    }

    fun insertScriptAsSubtitles(script: String, style: TextStylePreset = TextStylePreset.DARK_PILL) {
        val proj = _uiState.value.activeProject ?: return
        val lines = SubtitleEngine.splitScriptIntoLines(script, maxCharsPerLine = 68)
        if (lines.isEmpty()) {
            showToast("Hãy nhập nội dung phụ đề")
            return
        }
        val start = _uiState.value.playheadMs.coerceIn(0L, (proj.totalDurationMs - 1000L).coerceAtLeast(0L))
        val avail = (proj.totalDurationMs - start).coerceAtLeast(lines.size * 1500L)
        val cues = SubtitleEngine.distributeLinesOnTimeline(lines, start, avail)
        val overlays = SubtitleEngine.cuesToTextOverlays(cues, style = style)
        mutateProject { it.copy(textOverlays = it.textOverlays + overlays) }
        showToast("Đã chèn ${overlays.size} dòng phụ đề lên timeline")
    }

    fun translateScript(script: String, onTranslated: (String) -> Unit) {
        if (script.isBlank()) {
            showToast("Hãy nhập nội dung cần dịch")
            return
        }
        viewModelScope.launch {
            val st = _uiState.value
            _uiState.update { it.copy(voiceBusyText = "Đang dịch sang ${st.translateTarget.label}…") }
            runCatching {
                val lines = script.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                val translated = TranslatorEngine.translateLines(
                    lines = lines,
                    sourceLang = st.translateSource,
                    targetLang = st.translateTarget,
                    engine = st.translateEngine,
                    apiKey = effectiveTranslateKey(st),
                    tone = st.translateTone,
                    glossaryRaw = st.translateGlossary,
                    modelOverride = st.selectedTranslateModel,
                )
                if (st.bilingualSub) {
                    lines.zip(translated).joinToString("\n") { (orig, tr) -> "$orig\n$tr" }
                } else {
                    translated.joinToString("\n")
                }
            }.onSuccess { result ->
                _uiState.update { it.copy(voiceBusyText = null) }
                onTranslated(result)
                showToast("Đã dịch sang ${st.translateTarget.label}")
            }.onFailure { err ->
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast("Lỗi dịch: ${err.localizedMessage ?: "Kiểm tra kết nối mạng"}")
            }
        }
    }

    fun translateExistingSubtitles() {
        val proj = _uiState.value.activeProject ?: return
        if (proj.textOverlays.isEmpty()) {
            showToast("Chưa có phụ đề nào trên timeline để dịch")
            return
        }
        viewModelScope.launch {
            val st = _uiState.value
            _uiState.update { it.copy(voiceBusyText = "Đang dịch ${proj.textOverlays.size} dòng sub…") }
            runCatching {
                val originals = proj.textOverlays.map { it.text.replace('\n', ' ') }
                val durations = proj.textOverlays.map { (it.endMs - it.startMs).coerceAtLeast(500L) }
                val translated = TranslatorEngine.translateLines(
                    lines = originals,
                    sourceLang = st.translateSource,
                    targetLang = st.translateTarget,
                    engine = st.translateEngine,
                    apiKey = effectiveTranslateKey(st),
                    tone = st.translateTone,
                    glossaryRaw = st.translateGlossary,
                    durationsMs = durations,
                    modelOverride = st.selectedTranslateModel,
                )
                proj.textOverlays.mapIndexed { idx, item ->
                    val tr = translated.getOrElse(idx) { item.text }
                    val finalText = if (st.bilingualSub) {
                        "${SubtitleEngine.wrapSubtitleText(item.text.replace('\n', ' '), 32)}\n${SubtitleEngine.wrapSubtitleText(tr, 32)}"
                    } else {
                        SubtitleEngine.wrapSubtitleText(tr, 32)
                    }
                    item.copy(text = finalText)
                }
            }.onSuccess { updatedTexts ->
                mutateProject { it.copy(textOverlays = updatedTexts) }
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast(
                    if (st.bilingualSub) "Đã tạo sub song ngữ (${st.translateTarget.label})!"
                    else "Đã dịch toàn bộ ${updatedTexts.size} dòng sub sang ${st.translateTarget.label}!",
                )
            }.onFailure { err ->
                _uiState.update { it.copy(voiceBusyText = null) }
                showToast("Lỗi dịch sub: ${err.localizedMessage ?: "Kiểm tra kết nối mạng"}")
            }
        }
    }

    fun consumeToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    private fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
    }

    private fun currentClipId(): String? {
        val st = _uiState.value
        val proj = st.activeProject ?: return null
        return st.selectedClipId
            ?: TimelineEngine.locatePlayhead(proj, st.playheadMs)?.clip?.id
            ?: proj.clips.firstOrNull()?.id
    }

    private fun mutateProject(recordHistory: Boolean = true, transform: (MrcutProject) -> MrcutProject) {
        val current = _uiState.value.activeProject ?: return
        val updated = transform(current)
        if (updated == current) return
        if (recordHistory) {
            commitProject(updated)
        } else {
            _uiState.update {
                it.copy(
                    activeProject = updated,
                    playheadMs = it.playheadMs.coerceAtMost(updated.totalDurationMs),
                )
            }
            saveActiveProject()
        }
    }

    private fun commitProject(updated: MrcutProject) {
        val current = _uiState.value.activeProject
        if (current != null) {
            undoStack.addLast(current)
            if (undoStack.size > 30) undoStack.removeFirst()
            redoStack.clear()
        }
        _uiState.update {
            it.copy(
                activeProject = updated,
                playheadMs = it.playheadMs.coerceAtMost(updated.totalDurationMs),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        saveActiveProject()
        loadWaveformsForProject(updated)
    }

    private fun saveActiveProject() {
        val proj = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val updatedList = repo.saveProject(proj)
            _uiState.update { it.copy(projects = updatedList) }
        }
    }

    private fun loadFilmstripsForProject(project: MrcutProject) {
        project.clips.forEach { clip ->
            if (_uiState.value.clipFilmstrips[clip.id] != null) return@forEach
            viewModelScope.launch {
                val frames = repo.extractFilmstrip(
                    uriString = clip.uriString,
                    trimStartMs = clip.trimStartMs,
                    trimEndMs = clip.trimEndMs,
                    frameCount = 5,
                )
                if (frames.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(clipFilmstrips = st.clipFilmstrips + (clip.id to frames))
                    }
                }
            }
        }
    }

    private fun persistUriPermission(uri: Uri) {
        if (uri.scheme == "content") {
            runCatching {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
    }

    override fun onCleared() {
        exporter.cancel()
        voiceRecorder.release()
        AutoSubEngine.closeOffline()
        super.onCleared()
    }
}
