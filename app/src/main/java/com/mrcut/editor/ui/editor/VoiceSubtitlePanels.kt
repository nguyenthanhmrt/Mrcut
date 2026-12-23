package com.mrcut.editor.ui.editor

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mrcut.editor.engine.AutoSubMode
import com.mrcut.editor.engine.CloudAsrProvider
import com.mrcut.editor.engine.SubtitlePreset
import com.mrcut.editor.engine.TimelineEngine
import com.mrcut.editor.engine.TranslateEngineMode
import com.mrcut.editor.engine.TranslateLang
import com.mrcut.editor.engine.TranslateTone
import com.mrcut.editor.engine.WhisperModelTier
import com.mrcut.editor.model.TextAnimation
import com.mrcut.editor.model.TextStylePreset
import com.mrcut.editor.ui.MrcutColors
import com.mrcut.editor.ui.audio.AudioStudioTab
import com.mrcut.editor.ui.viewmodel.EditorUiState
import com.mrcut.editor.ui.viewmodel.EditorViewModel
import com.mrcut.editor.voice.VoiceEngineMode
import kotlin.math.roundToInt

@Composable
fun VoiceAiPanel(
    state: EditorUiState,
    viewModel: EditorViewModel,
    onPickCloneAudio: () -> Unit,
    onOpenAudioStudio: (AudioStudioTab) -> Unit,
    onStartSpeechDictation: ((String) -> Unit) -> Unit,
) {
    val dlProgress by viewModel.modelDownloadProgress.collectAsStateWithLifecycle()
    var script by remember { mutableStateOf("") }
    var alsoSub by remember { mutableStateOf(true) }
    var subStyle by remember { mutableStateOf(TextStylePreset.DARK_PILL) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 270.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Engine selector (VieNeu AI from BongAI vs Android System TTS)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VoiceEngineMode.entries.forEach { mode ->
                val selected = state.voiceEngine == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                        .border(
                            1.dp,
                            if (selected) MrcutColors.Primary else MrcutColors.Border,
                            RoundedCornerShape(10.dp),
                        )
                        .clickable { viewModel.setVoiceEngine(mode) }
                        .padding(vertical = 8.dp, horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (selected) MrcutColors.Primary else MrcutColors.TextPrimary,
                        maxLines = 1,
                    )
                }
            }
        }

        // Download progress bar if active
        if (dlProgress.active) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MrcutColors.Surface)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${dlProgress.label} (${(dlProgress.fraction * 100).roundToInt()}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MrcutColors.Primary,
                )
                LinearProgressIndicator(
                    progress = { dlProgress.fraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                    color = MrcutColors.Primary,
                    trackColor = MrcutColors.SurfaceCard,
                )
            }
        }

        // VieNeu AI Voices & Model Manager (from BongAI base)
        if (state.voiceEngine == VoiceEngineMode.VIENEU_NANO) {
            if (!state.hasNanoSynth && !dlProgress.active) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MrcutColors.Surface)
                        .border(1.dp, MrcutColors.Primary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "VieNeu v3 Nano (Bóng AI)",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MrcutColors.TextPrimary,
                        )
                        Text(
                            text = "11 giọng Việt tự nhiên offline (~270 MB)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MrcutColors.TextSecondary,
                        )
                    }
                    Button(
                        onClick = { viewModel.downloadNanoSynth() },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MrcutColors.Primary,
                            contentColor = MrcutColors.OnPrimary,
                        ),
                    ) {
                        Text("Tải model", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                    }
                }
            } else {
                // Voice preset chips + MP3 Clone button
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(state.nanoVoices, key = { it.id }) { voice ->
                        val selected = state.selectedNanoVoiceId == voice.id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                                .border(
                                    1.dp,
                                    if (selected) MrcutColors.Primary else MrcutColors.Border,
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable { viewModel.setSelectedNanoVoice(voice.id) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = voice.name,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = if (selected) MrcutColors.Primary else MrcutColors.TextPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                    item {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(MrcutColors.Secondary.copy(alpha = 0.2f))
                                .border(1.dp, MrcutColors.Secondary.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                .clickable {
                                    if (state.hasNanoClone) onPickCloneAudio()
                                    else viewModel.downloadNanoClone()
                                }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = if (state.hasNanoClone) "🧬 Clone MP3" else "⬇ Gói Clone (+92MB)",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MrcutColors.Secondary,
                            )
                        }
                    }
                    item {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(MrcutColors.PrimaryDim)
                                .border(1.dp, MrcutColors.Primary.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                .clickable { onOpenAudioStudio(AudioStudioTab.VIDEO_TO_AUDIO) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = "🎧 Tách/Cắt MP3",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MrcutColors.Primary,
                            )
                        }
                    }
                }
            }
        }

        // Script input + Mic STT button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = script,
                onValueChange = { script = it },
                placeholder = { Text("Nhập lời thoại lồng tiếng (mỗi dòng 1 câu)...", color = MrcutColors.TextMuted, fontSize = 12.sp) },
                maxLines = 3,
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MrcutColors.Primary,
                    unfocusedBorderColor = MrcutColors.BorderLight,
                    focusedTextColor = MrcutColors.TextPrimary,
                    unfocusedTextColor = MrcutColors.TextPrimary,
                ),
            )
            IconButton(
                onClick = {
                    onStartSpeechDictation { spoken ->
                        script = if (script.isBlank()) spoken else "$script\n$spoken"
                    }
                },
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MrcutColors.SurfaceCard),
            ) {
                Icon(Icons.Rounded.Mic, "Nói để nhập chữ", tint = MrcutColors.Primary)
            }
        }

        // Speed + Auto-insert subtitle checkbox
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { alsoSub = !alsoSub }) {
                Checkbox(
                    checked = alsoSub,
                    onCheckedChange = { alsoSub = it },
                    colors = CheckboxDefaults.colors(checkedColor = MrcutColors.Primary, checkmarkColor = MrcutColors.OnPrimary),
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("Chèn Sub khớp giọng", style = MaterialTheme.typography.labelMedium, color = MrcutColors.TextPrimary)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Tốc độ ${String.format("%.1f", state.voiceSpeed)}x", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
                IconButton(onClick = { viewModel.setVoiceSpeed(state.voiceSpeed - 0.1f) }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Rounded.Remove, null, tint = MrcutColors.TextSecondary, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = { viewModel.setVoiceSpeed(state.voiceSpeed + 0.1f) }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Rounded.Add, null, tint = MrcutColors.TextSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }

        if (state.voiceBusyText != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MrcutColors.Primary)
                Text(state.voiceBusyText, style = MaterialTheme.typography.labelMedium, color = MrcutColors.Primary)
            }
        }

        Button(
            onClick = { viewModel.generateVoiceover(script, alsoSub, subStyle) },
            enabled = state.voiceBusyText == null && script.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(42.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MrcutColors.Primary,
                contentColor = MrcutColors.OnPrimary,
            ),
        ) {
            Icon(Icons.Rounded.RecordVoiceOver, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (alsoSub) "Tạo giọng nói + Chèn Sub" else "Tạo giọng nói & ghép video",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold, fontSize = 13.sp),
            )
        }
    }
}

@Composable
fun SubtitleTranslatePanel(
    state: EditorUiState,
    viewModel: EditorViewModel,
    onPickSrtFile: () -> Unit,
    onExportSrtFile: () -> Unit,
    onStartSpeechDictation: ((String) -> Unit) -> Unit,
) {
    val project = state.activeProject ?: return
    val whisperDl by viewModel.whisperDownloadProgress.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf("auto") } // auto | create | list
    var script by remember { mutableStateOf("") }
    var subStyle by remember { mutableStateOf(TextStylePreset.DARK_PILL) }
    var showTargetMenu by remember { mutableStateOf(false) }
    var showSourceMenu by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var showFindReplace by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 310.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 3 Segmented Tabs: ⚡ Auto Sub | Tạo & Dịch | Danh sách (N)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                "auto" to "⚡ Auto Sub",
                "create" to "Tạo & Dịch",
                "list" to "Sub (${project.textOverlays.size})",
            ).forEach { (id, label) ->
                val sel = tab == id
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                        .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(10.dp))
                        .clickable { tab = id }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary,
                        maxLines = 1,
                    )
                }
            }
        }

        if (tab == "auto") {
            // Engine selector: Offline Whisper ONNX vs Groq/OpenAI API
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AutoSubMode.entries.forEach { mode ->
                    val sel = state.autoSubMode == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.Surface)
                            .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(10.dp))
                            .clickable { viewModel.setAutoSubMode(mode) }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (whisperDl.active) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MrcutColors.Surface)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "${whisperDl.label} (${(whisperDl.fraction * 100).roundToInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MrcutColors.Primary,
                    )
                    LinearProgressIndicator(
                        progress = { whisperDl.fraction },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                        color = MrcutColors.Primary,
                        trackColor = MrcutColors.SurfaceCard,
                    )
                }
            }

            if (state.autoSubMode == AutoSubMode.WHISPER_OFFLINE) {
                // Tier selector: Whisper Tiny (~55MB) vs Whisper Base (~105MB · Chuẩn hơn)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WhisperModelTier.entries.forEach { tier ->
                        val sel = state.whisperTier == tier
                        val ready = if (tier == WhisperModelTier.BASE) state.hasWhisperBase else state.hasWhisperTiny
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                                .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(8.dp))
                                .clickable { viewModel.setWhisperTier(tier) }
                                .padding(vertical = 6.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = (if (ready) "✓ " else "") + tier.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (!state.hasSelectedWhisperModel && !whisperDl.active) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MrcutColors.Surface)
                            .border(1.dp, MrcutColors.Primary.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Whisper ${state.whisperTier.name} ONNX + VAD", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = MrcutColors.TextPrimary)
                            Text("Lọc nhạc nền chống lặp chữ (~${state.whisperTier.approxMb} MB)", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
                        }
                        Button(
                            onClick = { viewModel.downloadWhisperOffline() },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MrcutColors.Primary, contentColor = MrcutColors.OnPrimary),
                        ) {
                            Text("Tải ngay", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }
            } else if (state.autoSubMode == AutoSubMode.GEMINI_AUDIO) {
                OutlinedTextField(
                    value = state.translateApiKey,
                    onValueChange = {
                        viewModel.setTranslateEngine(TranslateEngineMode.GEMINI)
                        viewModel.setTranslateApiKey(it)
                    },
                    placeholder = { Text("Dán 1 Gemini API Key duy nhất (vừa nghe video vừa dịch AI)", color = MrcutColors.TextMuted, fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MrcutColors.Primary,
                        unfocusedBorderColor = MrcutColors.BorderLight,
                        focusedTextColor = MrcutColors.TextPrimary,
                        unfocusedTextColor = MrcutColors.TextPrimary,
                    ),
                )
                ModelPickerRow(
                    label = "Gemini",
                    selectedModel = state.selectedTranslateModel.ifEmpty { "gemini-2.5-flash" },
                    models = state.availableTranslateModels,
                    isLoading = state.isRefreshingModels,
                    onSelect = { viewModel.setSelectedTranslateModel(it) },
                    onRefresh = {
                        viewModel.setTranslateEngine(TranslateEngineMode.GEMINI)
                        viewModel.refreshTranslateModels(silent = false)
                    },
                )
            } else {
                // Cloud API provider + Key input
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CloudAsrProvider.entries.forEach { prov ->
                        val sel = state.cloudAsrProvider == prov
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                                .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(8.dp))
                                .clickable { viewModel.setCloudAsrProvider(prov) }
                                .padding(vertical = 6.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (prov == CloudAsrProvider.GROQ) "Groq (Nhanh)" else "OpenAI",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = state.cloudAsrApiKey,
                    onValueChange = { viewModel.setCloudAsrApiKey(it) },
                    placeholder = { Text("Dán API Key (${state.cloudAsrProvider.name}) — tự cập nhật model mới nhất", color = MrcutColors.TextMuted, fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MrcutColors.Primary,
                        unfocusedBorderColor = MrcutColors.BorderLight,
                        focusedTextColor = MrcutColors.TextPrimary,
                        unfocusedTextColor = MrcutColors.TextPrimary,
                    ),
                )
                ModelPickerRow(
                    label = "Model ASR",
                    selectedModel = state.selectedAsrModel.ifEmpty { state.cloudAsrProvider.model },
                    models = state.availableAsrModels,
                    isLoading = state.isRefreshingModels,
                    onSelect = { viewModel.setSelectedAsrModel(it) },
                    onRefresh = { viewModel.refreshCloudAsrModels(silent = false) },
                )
            }

            // Source -> Target Language Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MrcutColors.SurfaceCard)
                            .clickable { showSourceMenu = true }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Gốc: ${state.translateSource.label}", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextPrimary, maxLines = 1)
                        Icon(Icons.Rounded.ArrowDropDown, null, tint = MrcutColors.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = showSourceMenu, onDismissRequest = { showSourceMenu = false }, containerColor = MrcutColors.SurfaceElevated) {
                        TranslateLang.entries.forEach { lang ->
                            DropdownMenuItem(
                                text = { Text(lang.label, color = MrcutColors.TextPrimary) },
                                onClick = { viewModel.setTranslateSource(lang); showSourceMenu = false },
                            )
                        }
                    }
                }
                Icon(Icons.Rounded.ArrowForward, null, tint = MrcutColors.Primary, modifier = Modifier.size(14.dp))
                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MrcutColors.SurfaceCard)
                            .clickable { showTargetMenu = true }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Dịch: ${state.translateTarget.label}", style = MaterialTheme.typography.labelSmall, color = MrcutColors.Primary, maxLines = 1)
                        Icon(Icons.Rounded.ArrowDropDown, null, tint = MrcutColors.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = showTargetMenu, onDismissRequest = { showTargetMenu = false }, containerColor = MrcutColors.SurfaceElevated) {
                        TranslateLang.entries.filter { it != TranslateLang.AUTO }.forEach { lang ->
                            DropdownMenuItem(
                                text = { Text(lang.label, color = MrcutColors.TextPrimary) },
                                onClick = { viewModel.setTranslateTarget(lang); showTargetMenu = false },
                            )
                        }
                    }
                }
            }

            // Pipeline toggles: Auto-Translate + Bilingual + 1-Tap Auto-Dubbing
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ToggleChip(
                    modifier = Modifier.weight(1f),
                    label = "Auto Dịch",
                    checked = state.autoTranslateAfterSub,
                    onClick = { viewModel.setAutoTranslateAfterSub(!state.autoTranslateAfterSub) },
                )
                ToggleChip(
                    modifier = Modifier.weight(1f),
                    label = "Song ngữ",
                    checked = state.bilingualSub,
                    onClick = { viewModel.setBilingualSub(!state.bilingualSub) },
                )
                ToggleChip(
                    modifier = Modifier.weight(1f),
                    label = "Auto Lồng tiếng",
                    checked = state.autoDubAfterSub,
                    accent = MrcutColors.Secondary,
                    onClick = { viewModel.setAutoDubAfterSub(!state.autoDubAfterSub) },
                )
            }

            // Context-Aware AI Translator Engine + Tone + Glossary
            if (state.autoTranslateAfterSub) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(TranslateEngineMode.entries) { eng ->
                        val sel = state.translateEngine == eng
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                                .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(8.dp))
                                .clickable { viewModel.setTranslateEngine(eng) }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = eng.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium),
                                color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary,
                            )
                        }
                    }
                }

                if (state.translateEngine != TranslateEngineMode.GOOGLE_GTX) {
                    OutlinedTextField(
                        value = state.translateApiKey,
                        onValueChange = { viewModel.setTranslateApiKey(it) },
                        placeholder = {
                            Text("API Key ${state.translateEngine.label} — tự tải model mới nhất", color = MrcutColors.TextMuted, fontSize = 10.sp)
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MrcutColors.Primary,
                            unfocusedBorderColor = MrcutColors.BorderLight,
                            focusedTextColor = MrcutColors.TextPrimary,
                            unfocusedTextColor = MrcutColors.TextPrimary,
                        ),
                    )
                    ModelPickerRow(
                        label = "Model dịch",
                        selectedModel = state.selectedTranslateModel,
                        models = state.availableTranslateModels,
                        isLoading = state.isRefreshingModels,
                        onSelect = { viewModel.setSelectedTranslateModel(it) },
                        onRefresh = { viewModel.refreshTranslateModels(silent = false) },
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(TranslateTone.entries) { tone ->
                            val sel = state.translateTone == tone
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (sel) MrcutColors.Secondary.copy(alpha = 0.22f) else MrcutColors.Surface)
                                    .border(1.dp, if (sel) MrcutColors.Secondary else MrcutColors.Border, RoundedCornerShape(8.dp))
                                    .clickable { viewModel.setTranslateTone(tone) }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(tone.label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = if (sel) MrcutColors.Secondary else MrcutColors.TextSecondary)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = state.translateGlossary,
                    onValueChange = { viewModel.setTranslateGlossary(it) },
                    placeholder = { Text("Từ điển tên riêng (vd: Mrcut=Mrcut, CapCut=CapCut)", color = MrcutColors.TextMuted, fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MrcutColors.Primary,
                        unfocusedBorderColor = MrcutColors.BorderLight,
                        focusedTextColor = MrcutColors.TextPrimary,
                        unfocusedTextColor = MrcutColors.TextPrimary,
                    ),
                )
            }

            if (state.voiceBusyText != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MrcutColors.Primary)
                    Text(state.voiceBusyText, style = MaterialTheme.typography.labelMedium, color = MrcutColors.Primary)
                }
            }

            Button(
                onClick = { viewModel.runAutoSubPipeline() },
                enabled = state.voiceBusyText == null && !whisperDl.active,
                modifier = Modifier.fillMaxWidth().height(42.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MrcutColors.Primary,
                    contentColor = MrcutColors.OnPrimary,
                ),
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (state.autoDubAfterSub) "Chạy Auto Sub + Dịch + Lồng tiếng AI" else "Chạy Auto Sub từ video (1 chạm)",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold),
                )
            }
            return@Column
        }

        if (tab == "list") {
            // 5 One-Tap CapCut Subtitle Presets + Karaoke + AI Title + Find/Replace + Export .SRT
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Mẫu Sub & Tiện ích:", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(
                        onClick = { viewModel.generateSocialCopy() },
                        enabled = project.textOverlays.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Text("✨ Tiêu đề", color = MrcutColors.Secondary, style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(
                        onClick = {
                            val anyKaraoke = project.textOverlays.any { it.karaokeEnabled }
                            viewModel.toggleKaraokeAllSubtitles(!anyKaraoke)
                        },
                        enabled = project.textOverlays.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Text("🎤 Karaoke", color = MrcutColors.Warning, style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(
                        onClick = { showFindReplace = !showFindReplace },
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Text("Tìm/Sửa", color = MrcutColors.TextPrimary, style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(
                        onClick = onExportSrtFile,
                        enabled = project.textOverlays.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Text(".SRT", color = MrcutColors.Primary, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(SubtitlePreset.entries) { preset ->
                    val sel = preset == state.selectedSubPreset
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                            .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(8.dp))
                            .clickable { viewModel.applySubtitlePreset(preset) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(preset.label, style = MaterialTheme.typography.labelSmall, color = if (sel) MrcutColors.Primary else MrcutColors.TextPrimary)
                    }
                }
            }

            if (showFindReplace) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it },
                        placeholder = { Text("Tìm từ...", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = replaceQuery,
                        onValueChange = { replaceQuery = it },
                        placeholder = { Text("Thay bằng...", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            viewModel.findAndReplaceSubtitles(findQuery, replaceQuery)
                            findQuery = ""; replaceQuery = ""; showFindReplace = false
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MrcutColors.Primary, contentColor = MrcutColors.OnPrimary),
                    ) {
                        Text("Đổi", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(TextAnimation.entries) { anim ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MrcutColors.Surface)
                            .border(1.dp, MrcutColors.Border, RoundedCornerShape(8.dp))
                            .clickable { viewModel.applyAnimationToAllSubtitles(anim) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text("✨ ${anim.label}", style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextPrimary)
                    }
                }
            }

            if (project.textOverlays.isEmpty()) {
                Text(
                    text = "Chưa có phụ đề nào. Hãy dùng tab ⚡ Auto Sub hoặc Tạo & Dịch.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MrcutColors.TextMuted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                project.textOverlays.sortedBy { it.startMs }.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MrcutColors.Surface)
                            .border(
                                1.dp,
                                if (item.id == state.selectedTextId) MrcutColors.Primary else MrcutColors.Border,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                viewModel.selectText(item.id)
                                viewModel.setPlayheadMs(item.startMs)
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${TimelineEngine.formatTimecode(item.startMs)} → ${TimelineEngine.formatTimecode(item.endMs)} · ${item.animation.label}",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                color = MrcutColors.Primary,
                            )
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.labelMedium,
                                color = MrcutColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModel.updateTextOverlay(item.id) {
                                    it.copy(endMs = (it.endMs - 500L).coerceAtLeast(it.startMs + 400L))
                                }
                            },
                            modifier = Modifier.size(26.dp),
                        ) {
                            Icon(Icons.Rounded.Remove, "Rút ngắn", tint = MrcutColors.TextSecondary, modifier = Modifier.size(15.dp))
                        }
                        IconButton(
                            onClick = {
                                viewModel.updateTextOverlay(item.id) {
                                    it.copy(endMs = (it.endMs + 500L).coerceAtMost(project.totalDurationMs.coerceAtLeast(it.startMs + 500L)))
                                }
                            },
                            modifier = Modifier.size(26.dp),
                        ) {
                            Icon(Icons.Rounded.Add, "Kéo dài", tint = MrcutColors.TextSecondary, modifier = Modifier.size(15.dp))
                        }
                        IconButton(
                            onClick = { viewModel.deleteTextOverlay(item.id) },
                            modifier = Modifier.size(26.dp),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, "Xóa sub", tint = MrcutColors.Error, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
            return@Column
        }

        // Quick action row: Import .SRT, Dictate Mic, Translate existing subs
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SubActionPill(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.UploadFile,
                label = "Nhập .SRT",
                onClick = onPickSrtFile,
            )
            SubActionPill(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Mic,
                label = "Nói thành Sub",
                onClick = {
                    onStartSpeechDictation { spoken ->
                        script = if (script.isBlank()) spoken else "$script\n$spoken"
                    }
                },
            )
            SubActionPill(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Translate,
                label = "Dịch Sub cũ",
                highlighted = true,
                onClick = { viewModel.translateExistingSubtitles() },
            )
        }

        // Translation target language + Bilingual toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MrcutColors.SurfaceCard)
                        .border(1.dp, MrcutColors.BorderLight, RoundedCornerShape(10.dp))
                        .clickable { showTargetMenu = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.GTranslate, null, tint = MrcutColors.Primary, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Dịch sang: ${state.translateTarget.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MrcutColors.TextPrimary,
                    )
                    Icon(Icons.Rounded.ArrowDropDown, null, tint = MrcutColors.TextSecondary, modifier = Modifier.size(16.dp))
                }
                DropdownMenu(
                    expanded = showTargetMenu,
                    onDismissRequest = { showTargetMenu = false },
                    containerColor = MrcutColors.SurfaceElevated,
                ) {
                    TranslateLang.entries.filter { it != TranslateLang.AUTO }.forEach { lang ->
                        DropdownMenuItem(
                            text = { Text(lang.label, color = MrcutColors.TextPrimary) },
                            onClick = {
                                viewModel.setTranslateTarget(lang)
                                showTargetMenu = false
                            },
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (state.bilingualSub) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                    .border(
                        1.dp,
                        if (state.bilingualSub) MrcutColors.Primary else MrcutColors.Border,
                        RoundedCornerShape(10.dp),
                    )
                    .clickable { viewModel.setBilingualSub(!state.bilingualSub) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (state.bilingualSub) "✓ Song ngữ" else "Song ngữ",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (state.bilingualSub) MrcutColors.Primary else MrcutColors.TextSecondary,
                )
            }
        }

        // Script / Subtitle text input
        OutlinedTextField(
            value = script,
            onValueChange = { script = it },
            placeholder = { Text("Dán lời thoại / phụ đề (mỗi dòng 1 câu) để dịch & chèn sub...", color = MrcutColors.TextMuted, fontSize = 12.sp) },
            maxLines = 3,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MrcutColors.Primary,
                unfocusedBorderColor = MrcutColors.BorderLight,
                focusedTextColor = MrcutColors.TextPrimary,
                unfocusedTextColor = MrcutColors.TextPrimary,
            ),
        )

        // Style selector
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(TextStylePreset.entries) { style ->
                val sel = style == subStyle
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (sel) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
                        .border(1.dp, if (sel) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(8.dp))
                        .clickable { subStyle = style }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(style.label, style = MaterialTheme.typography.labelSmall, color = MrcutColors.TextPrimary)
                }
            }
        }

        if (state.voiceBusyText != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MrcutColors.Primary)
                Text(state.voiceBusyText, style = MaterialTheme.typography.labelMedium, color = MrcutColors.Primary)
            }
        }

        // Bottom CTA buttons: Dịch | Chèn Sub
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { viewModel.translateScript(script) { translated -> script = translated } },
                enabled = state.voiceBusyText == null && script.isNotBlank(),
                modifier = Modifier.weight(1f).height(40.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MrcutColors.Primary),
            ) {
                Icon(Icons.Rounded.Translate, null, tint = MrcutColors.Primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Dịch ngay", color = MrcutColors.Primary, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
            }
            Button(
                onClick = {
                    viewModel.insertScriptAsSubtitles(script, subStyle)
                    script = ""
                },
                enabled = state.voiceBusyText == null && script.isNotBlank(),
                modifier = Modifier.weight(1f).height(40.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MrcutColors.Primary,
                    contentColor = MrcutColors.OnPrimary,
                ),
            ) {
                Icon(Icons.Rounded.Subtitles, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Chèn Sub", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
            }
        }
    }
}

@Composable
private fun ModelPickerRow(
    label: String,
    selectedModel: String,
    models: List<String>,
    isLoading: Boolean,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MrcutColors.Surface)
                    .border(1.dp, MrcutColors.Border, RoundedCornerShape(8.dp))
                    .clickable { if (models.isNotEmpty()) expanded = true else onRefresh() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "$label: ${selectedModel.ifEmpty { "Mặc định" }}" + if (models.isNotEmpty()) " (${models.size})" else "",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                    color = MrcutColors.Primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Rounded.ArrowDropDown, null, tint = MrcutColors.TextSecondary, modifier = Modifier.size(16.dp))
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = MrcutColors.SurfaceElevated,
            ) {
                models.take(20).forEach { m ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (m == selectedModel) "✓ $m" else m,
                                color = if (m == selectedModel) MrcutColors.Primary else MrcutColors.TextPrimary,
                                fontSize = 12.sp,
                            )
                        },
                        onClick = {
                            onSelect(m)
                            expanded = false
                        },
                    )
                }
            }
        }
        IconButton(
            onClick = onRefresh,
            enabled = !isLoading,
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MrcutColors.SurfaceCard),
        ) {
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = MrcutColors.Primary)
            } else {
                Icon(Icons.Rounded.Refresh, "Cập nhật model mới nhất", tint = MrcutColors.Primary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun ToggleChip(
    modifier: Modifier = Modifier,
    label: String,
    checked: Boolean,
    accent: Color = MrcutColors.Primary,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (checked) accent.copy(alpha = 0.2f) else MrcutColors.SurfaceCard)
            .border(1.dp, if (checked) accent else MrcutColors.Border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (checked) "✓ $label" else label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium),
            color = if (checked) accent else MrcutColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SubActionPill(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (highlighted) MrcutColors.PrimaryDim else MrcutColors.SurfaceCard)
            .border(1.dp, if (highlighted) MrcutColors.Primary else MrcutColors.Border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, label, tint = if (highlighted) MrcutColors.Primary else MrcutColors.TextPrimary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (highlighted) MrcutColors.Primary else MrcutColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
