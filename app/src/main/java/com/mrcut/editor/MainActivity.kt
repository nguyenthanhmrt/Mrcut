package com.mrcut.editor

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mrcut.editor.model.EditorTool
import com.mrcut.editor.ui.AppTheme
import com.mrcut.editor.ui.MrcutColors
import com.mrcut.editor.ui.audio.AudioStudioTab
import com.mrcut.editor.ui.audio.AudioToolsScreen
import com.mrcut.editor.ui.editor.EditorScreen
import com.mrcut.editor.ui.home.HomeScreen
import com.mrcut.editor.ui.viewmodel.EditorViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestHighestRefreshRate()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            AppTheme {
                MrcutRoot()
            }
        }
    }

    /**
     * Requests the highest native display mode (e.g. 120Hz LTPO on Vivo X200 Pro / Android 17)
     * so timeline scrubbing and spring transitions never drop to 60Hz.
     */
    private fun requestHighestRefreshRate() {
        runCatching {
            val activeDisplay = display ?: return
            val bestMode = activeDisplay.supportedModes
                .filter { it.physicalWidth == activeDisplay.mode.physicalWidth && it.physicalHeight == activeDisplay.mode.physicalHeight }
                .maxByOrNull { it.refreshRate }
            val attrs = window.attributes
            if (bestMode != null) {
                attrs.preferredDisplayModeId = bestMode.modeId
                attrs.preferredRefreshRate = bestMode.refreshRate
            } else {
                attrs.preferredRefreshRate = 120f
            }
            window.attributes = attrs
        }
    }
}

@Composable
private fun MrcutRoot(viewModel: EditorViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingInitialTool by remember { mutableStateOf(EditorTool.NONE) }
    var pickingForAppend by remember { mutableStateOf(false) }
    var openAudioStudioTab by remember { mutableStateOf<AudioStudioTab?>(null) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            if (pickingForAppend && state.activeProject != null) {
                viewModel.appendClips(uris)
            } else {
                viewModel.createProjectFromUris(uris, pendingInitialTool)
            }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.setAudioFromUri(uri)
        }
    }

    val imageOverlayPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.addImageOverlay(uri)
        }
    }

    val cloneAudioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.cloneVoiceFromUri(uri)
        }
    }

    val context = LocalContext.current
    val srtPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importSrtFromUri(uri)
        }
    }

    val srtExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportSrtToUri(uri)
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startVoiceRecording()
        }
    }

    var speechCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                speechCallback?.invoke(spoken)
            }
        }
        speechCallback = null
    }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeToast()
    }

    Scaffold(
        containerColor = MrcutColors.Background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding().coerceAtMost(0.dp)),
        ) {
            if (openAudioStudioTab != null) {
                AudioToolsScreen(
                    initialTab = openAudioStudioTab!!,
                    hasNanoClone = state.hasNanoClone,
                    onBack = { openAudioStudioTab = null },
                    onCloneVoiceUri = { uri ->
                        openAudioStudioTab = null
                        viewModel.cloneVoiceFromUri(uri)
                    },
                )
            } else if (state.activeProject == null) {
                HomeScreen(
                    state = state,
                    onPickVideos = { tool ->
                        pendingInitialTool = tool
                        pickingForAppend = false
                        videoPicker.launch(arrayOf("video/*"))
                    },
                    onOpenAudioStudio = { tab -> openAudioStudioTab = tab },
                    onCreateDemo = { viewModel.createDemoProject() },
                    onOpenProject = { viewModel.openProject(it) },
                    onRenameProject = { id, name -> viewModel.renameProject(id, name) },
                    onDuplicateProject = { viewModel.duplicateProject(it) },
                    onDeleteProject = { viewModel.deleteProject(it) },
                )
            } else {
                EditorScreen(
                    state = state,
                    exportState = exportState,
                    viewModel = viewModel,
                    onAddClips = {
                        pickingForAppend = true
                        videoPicker.launch(arrayOf("video/*"))
                    },
                    onPickAudio = {
                        audioPicker.launch(arrayOf("audio/*"))
                    },
                    onPickImageOverlay = {
                        imageOverlayPicker.launch(arrayOf("image/*"))
                    },
                    onPickCloneAudio = {
                        cloneAudioPicker.launch(arrayOf("audio/*"))
                    },
                    onOpenAudioStudio = { tab -> openAudioStudioTab = tab },
                    onPickSrtFile = {
                        srtPicker.launch(arrayOf("*/*"))
                    },
                    onExportSrtFile = {
                        val name = (state.activeProject?.name ?: "Mrcut").replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
                        srtExporter.launch("${name}_sub.srt")
                    },
                    onStartLiveRecording = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            viewModel.startVoiceRecording()
                        } else {
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onStartSpeechDictation = { onResult ->
                        speechCallback = onResult
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Nói nội dung phụ đề / lồng tiếng…")
                        }
                        runCatching { speechLauncher.launch(intent) }
                    },
                )
            }
        }
    }
}
