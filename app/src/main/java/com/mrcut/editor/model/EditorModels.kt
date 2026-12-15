package com.mrcut.editor.model

import java.util.UUID

enum class AspectRatioPreset(val label: String, val ratio: Float?) {
    ORIGINAL("Gốc", null),
    PORTRAIT_9_16("9:16", 9f / 16f),
    LANDSCAPE_16_9("16:9", 16f / 9f),
    SQUARE_1_1("1:1", 1f),
    SOCIAL_4_5("4:5", 4f / 5f),
}

enum class FilterPreset(
    val label: String,
    val rScale: Float = 1f,
    val gScale: Float = 1f,
    val bScale: Float = 1f,
    val contrastBoost: Float = 0f,
    val saturationBoost: Float = 0f,
    val brightnessBoost: Float = 0f,
    val isGrayscale: Boolean = false,
) {
    NONE("Gốc"),
    CINEMATIC("Điện ảnh", rScale = 0.96f, gScale = 1.02f, bScale = 1.08f, contrastBoost = 0.16f, saturationBoost = -0.15f),
    WARM("Ấm áp", rScale = 1.12f, gScale = 1.04f, bScale = 0.88f, brightnessBoost = 0.04f),
    COOL("Lạnh lùng", rScale = 0.88f, gScale = 1.0f, bScale = 1.14f, contrastBoost = 0.08f),
    BW("Đen trắng", contrastBoost = 0.18f, isGrayscale = true),
    VINTAGE("Cổ điển", rScale = 1.10f, gScale = 1.02f, bScale = 0.80f, contrastBoost = -0.05f, saturationBoost = -0.25f),
    VIVID("Rực rỡ", rScale = 1.05f, gScale = 1.04f, bScale = 1.05f, contrastBoost = 0.15f, saturationBoost = 0.35f),
    FILM("Phim nhựa", rScale = 1.04f, gScale = 0.98f, bScale = 0.92f, contrastBoost = 0.22f, saturationBoost = -0.10f),
    NEON("Đêm neon", rScale = 1.08f, gScale = 0.94f, bScale = 1.18f, contrastBoost = 0.20f, saturationBoost = 0.30f),
    DREAMY("Mơ màng", rScale = 1.06f, gScale = 1.02f, bScale = 1.08f, brightnessBoost = 0.08f, contrastBoost = -0.08f),
}

enum class TextStylePreset(
    val label: String,
    val textColor: Long,
    val backgroundColor: Long?,
    val strokeColor: Long?,
) {
    CLASSIC_OUTLINE("Viền đen", 0xFFFFFFFF, null, 0xFF000000),
    YELLOW_BADGE("Nền vàng", 0xFF0A0A0D, 0xFFFACC15, null),
    DARK_PILL("Nền đen mờ", 0xFFFFFFFF, 0xCC111118, null),
    NEON_CYAN("Neon Cyan", 0xFF00E5FF, 0xBB041318, 0xFF00E5FF),
    CORAL_POP("Hồng nổi bật", 0xFFFFFFFF, 0xFFFF2E63, null),
    BOLD_TITLE("Tiêu đề lớn", 0xFFFFFFFF, null, 0xFF00E5FF),
}

enum class TextFontFamily(val label: String) {
    DEFAULT("Hiện đại"),
    SERIF("Điện ảnh"),
    MONOSPACE("Kỹ thuật"),
    CURSIVE("Viết tay"),
}

enum class TextAnimation(val label: String) {
    NONE("Tĩnh"),
    FADE("Mờ dần"),
    POP("Bật nổi"),
    SLIDE_UP("Trượt lên"),
}

enum class TransitionType(val label: String) {
    NONE("Không"),
    FADE_BLACK("Mờ đen"),
    FLASH_WHITE("Chớp trắng"),
    ZOOM_IN("Phóng to"),
}

enum class ExportResolution(val label: String, val shortSidePx: Int) {
    P480("480P", 480),
    P720("720P", 720),
    P1080("1080P", 1080),
}

enum class EditorTool(val label: String) {
    NONE(""),
    EDIT("Chỉnh sửa"),
    AUDIO("Âm thanh"),
    VOICE("Giọng AI"),
    SUBTITLE("Dịch & Sub"),
    TEXT("Văn bản"),
    OVERLAY("Lớp phủ"),
    STICKER("Nhãn dán"),
    FILTER("Bộ lọc"),
    ADJUST("Điều chỉnh"),
    RATIO("Tỷ lệ"),
}

data class VideoClip(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val displayName: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Float = 1.0f,
    val volume: Float = 1.0f,
    val isMuted: Boolean = false,
    val rotationDegrees: Int = 0,
    val flipHorizontal: Boolean = false,
    val filter: FilterPreset = FilterPreset.NONE,
    val filterIntensity: Float = 1.0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val transitionOut: TransitionType = TransitionType.NONE,
    val transitionDurationMs: Long = 500L,
) {
    val trimmedSourceDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(100L)

    val effectiveDurationMs: Long
        get() = (trimmedSourceDurationMs / speed.coerceIn(0.25f, 4.0f)).toLong().coerceAtLeast(100L)
}

data class TextOverlayItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val xFraction: Float = 0.5f,
    val yFraction: Float = 0.72f,
    val fontSizeSp: Float = 26f,
    val style: TextStylePreset = TextStylePreset.CLASSIC_OUTLINE,
    val animation: TextAnimation = TextAnimation.NONE,
    val fontFamily: TextFontFamily = TextFontFamily.DEFAULT,
    val customTextColor: Long? = null,
    val karaokeEnabled: Boolean = false,
    val highlightColorHex: Long = 0xFFFACC15,
)

data class ImageOverlayItem(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val startMs: Long,
    val endMs: Long,
    val xFraction: Float = 0.78f,
    val yFraction: Float = 0.18f,
    val scale: Float = 0.35f,
    val opacity: Float = 0.92f,
)

data class StickerOverlayItem(
    val id: String = UUID.randomUUID().toString(),
    val emoji: String,
    val startMs: Long,
    val endMs: Long,
    val xFraction: Float = 0.5f,
    val yFraction: Float = 0.35f,
    val scale: Float = 1.0f,
)

data class AudioTrackItem(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val displayName: String,
    val sourceDurationMs: Long,
    val startOnTimelineMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val volume: Float = 0.8f,
) {
    val effectiveDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(100L)
}

data class ExportConfig(
    val resolution: ExportResolution = ExportResolution.P1080,
    val fps: Int = 30,
)

data class MrcutProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Dự án mới",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val aspectRatio: AspectRatioPreset = AspectRatioPreset.PORTRAIT_9_16,
    val blurBackground: Boolean = false,
    val autoDuckingEnabled: Boolean = true,
    val clips: List<VideoClip> = emptyList(),
    val textOverlays: List<TextOverlayItem> = emptyList(),
    val imageOverlays: List<ImageOverlayItem> = emptyList(),
    val stickerOverlays: List<StickerOverlayItem> = emptyList(),
    val audioTrack: AudioTrackItem? = null,
    val voiceoverTrack: AudioTrackItem? = null,
) {
    val totalDurationMs: Long
        get() = clips.sumOf { it.effectiveDurationMs }
}

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Float, val statusText: String) : ExportState
    data class Success(val outputUri: String, val displayPath: String, val sizeBytes: Long) : ExportState
    data class Error(val message: String) : ExportState
}
