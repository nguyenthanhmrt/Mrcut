package com.mrcut.editor.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.mrcut.editor.voice.AudioDsp
import de.sciss.jump3r.mp3.*
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

enum class AudioOutputFormat(val label: String, val ext: String, val mime: String) {
    MP3("MP3", "mp3", "audio/mpeg"),
    WAV("WAV", "wav", "audio/wav"),
    M4A("M4A", "m4a", "audio/mp4"),
}

enum class AudioQualityPreset(
    val label: String,
    val detail: String,
    val bitrateKbps: Int,
    val sampleRate: Int,
    val mono: Boolean,
) {
    CLONE_64K("64 kbps", "Siêu nhẹ · Mono 24kHz (Clone)", 64, 24_000, true),
    COMPACT_96K("96 kbps", "Gọn nhẹ · Mono 44.1kHz", 96, 44_100, true),
    STANDARD_128K("128 kbps", "Tiêu chuẩn · Stereo 44.1kHz", 128, 44_100, false),
    HIGH_192K("192 kbps", "Chất lượng cao · Stereo", 192, 44_100, false),
}

data class AudioConvertResult(
    val outputUri: Uri,
    val localCacheFile: File,
    val displayPath: String,
    val format: AudioOutputFormat,
    val originalBytes: Long,
    val outputBytes: Long,
    val durationMs: Long,
)

/**
 * All-in-one Audio Studio engine for Mrcut:
 * - Extract & convert Video -> MP3 / WAV / M4A (tuned for VieNeu Voice Cloning)
 * - Trim MP3 / WAV / M4A / Video audio with millisecond precision
 * - Compress MP3 / M4A with selectable bitrate (64k / 96k / 128k / 192k)
 */
object AudioConverterEngine {

    suspend fun queryFileSize(context: Context, uri: Uri): Long = withContext(Dispatchers.IO) {
        if (uri.scheme == "file" && uri.path != null) {
            return@withContext File(uri.path!!).length()
        }
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
            } ?: 0L
        }.getOrDefault(0L)
    }

    suspend fun processAudio(
        context: Context,
        sourceUri: Uri,
        baseName: String,
        format: AudioOutputFormat,
        preset: AudioQualityPreset,
        trimStartMs: Long,
        trimEndMs: Long,
        normalizeForClone: Boolean,
        onProgress: (Float, String) -> Unit,
    ): AudioConvertResult = withContext(Dispatchers.IO) {
        val origSize = queryFileSize(context, sourceUri)
        suspend fun emit(p: Float, msg: String) = withContext(Dispatchers.Main) { onProgress(p, msg) }

        emit(0.08f, "Đang giải mã âm thanh gốc…")
        val decoded = decodeAudioChannels(context, sourceUri, trimStartMs, trimEndMs)
        if (decoded.left.isEmpty()) {
            throw IOException("File không chứa track âm thanh hoặc đoạn cắt rỗng.")
        }

        val targetSr = preset.sampleRate
        val wantMono = preset.mono || format == AudioOutputFormat.WAV || normalizeForClone || decoded.right == null

        emit(0.35f, "Đang xử lý & lấy mẫu ${targetSr / 1000} kHz…")
        var left = if (wantMono && decoded.right != null) {
            FloatArray(decoded.left.size) { i -> (decoded.left[i] + decoded.right[i]) * 0.5f }
        } else {
            decoded.left
        }
        var right = if (wantMono) null else decoded.right

        if (decoded.sampleRate != targetSr) {
            left = AudioDsp.resample(left, decoded.sampleRate, targetSr)
            if (right != null) right = AudioDsp.resample(right, decoded.sampleRate, targetSr)
        }

        if (normalizeForClone) {
            left = AudioDsp.trimAndFade(left, targetSr)
            val peak = left.maxOfOrNull { abs(it) }?.takeIf { it > 1e-5f } ?: 1f
            val gain = (0.89f / peak).coerceAtMost(4f)
            for (i in left.indices) left[i] = (left[i] * gain).coerceIn(-1f, 1f)
            right = null
        }

        val durationMs = (left.size * 1000L) / targetSr
        val cacheDir = File(context.cacheDir, "audio_studio").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeBase = baseName.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(24).ifBlank { "Mrcut" }
        val fileName = "${safeBase}_${stamp}.${format.ext}"
        val tempOut = File(cacheDir, fileName)
        if (tempOut.exists()) tempOut.delete()

        when (format) {
            AudioOutputFormat.WAV -> {
                emit(0.70f, "Đang xuất WAV 16-bit lossless…")
                AudioDsp.writeWav(tempOut, left, targetSr)
            }
            AudioOutputFormat.M4A -> {
                emit(0.55f, "Đang mã hóa M4A (AAC ${preset.bitrateKbps} kbps)…")
                encodeM4a(left, right, targetSr, preset.bitrateKbps * 1000, tempOut)
            }
            AudioOutputFormat.MP3 -> {
                emit(0.55f, "Đang mã hóa MP3 (LAME ${preset.bitrateKbps} kbps)…")
                encodeMp3Lame(left, right, targetSr, preset.bitrateKbps, tempOut) { frac ->
                    onProgress(0.55f + frac * 0.35f, "Đang nén MP3… ${(frac * 100).toInt()}%")
                }
            }
        }

        emit(0.94f, "Đang lưu vào Music/Mrcut/…")
        val saved = saveAudioToMusic(context, tempOut, fileName, format.mime)
            ?: throw IOException("Không thể lưu file vào thư mục Music/Mrcut/")

        emit(1.0f, "Hoàn tất!")
        AudioConvertResult(
            outputUri = saved.first,
            localCacheFile = tempOut,
            displayPath = saved.second,
            format = format,
            originalBytes = origSize,
            outputBytes = tempOut.length(),
            durationMs = durationMs,
        )
    }

    private data class DecodedPcm(
        val left: FloatArray,
        val right: FloatArray?,
        val sampleRate: Int,
    )

    private fun decodeAudioChannels(
        context: Context,
        uri: Uri,
        trimStartMs: Long,
        trimEndMs: Long,
    ): DecodedPcm {
        val ex = MediaExtractor()
        try {
            if (uri.scheme == "file" && uri.path != null) ex.setDataSource(uri.path!!)
            else ex.setDataSource(context, uri, null)

            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return DecodedPcm(FloatArray(0), null, 44100)

            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return DecodedPcm(FloatArray(0), null, 44100)

            val startUs = trimStartMs.coerceAtLeast(0L) * 1000L
            val endUs = if (trimEndMs > trimStartMs) trimEndMs * 1000L else Long.MAX_VALUE
            if (startUs > 0L) {
                ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()

            val pcm = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            try {
                while (!outDone) {
                    if (!inDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val st = ex.sampleTime
                            if (st < 0 || st > endUs) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inDone = true
                            } else {
                                val n = ex.readSampleData(codec.getInputBuffer(inIdx)!!, 0)
                                if (n < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inDone = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, n, st, 0)
                                    ex.advance()
                                }
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            codec.outputFormat.let {
                                sr = it.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                ch = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        outIdx >= 0 -> {
                            if (info.size > 0 && info.presentationTimeUs >= startUs - 30_000L) {
                                val b = codec.getOutputBuffer(outIdx)!!
                                val arr = ByteArray(info.size)
                                b.position(info.offset)
                                b.get(arr)
                                pcm.write(arr)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }

            val bytes = pcm.toByteArray()
            if (bytes.size < 4) return DecodedPcm(FloatArray(0), null, sr)
            val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val channels = ch.coerceAtLeast(1)
            val frames = sb.remaining() / channels
            if (channels == 1) {
                val left = FloatArray(frames) { sb.get(it) / 32768f }
                return DecodedPcm(left, null, sr)
            }
            val left = FloatArray(frames) { f -> sb.get(f * channels) / 32768f }
            val right = FloatArray(frames) { f -> sb.get(f * channels + 1) / 32768f }
            return DecodedPcm(left, right, sr)
        } finally {
            runCatching { ex.release() }
        }
    }

    /**
     * Pure-Java LAME MP3 encoder via jump3r (zero javax.sound dependency, real MPEG-1/2 Layer III).
     */
    internal fun encodeMp3Lame(
        left: FloatArray,
        right: FloatArray?,
        sampleRate: Int,
        bitrateKbps: Int,
        outFile: File,
        onProgress: ((Float) -> Unit)? = null,
    ) {
        val channels = if (right != null) 2 else 1
        val lame = Lame()
        val ga = GainAnalysis()
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val parse = Parse()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        parse.setModules(ver, id3, p)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        val gfp = lame.lame_init()
        id3.id3tag_init(gfp)
        gfp.write_id3tag_automatic = false
        gfp.num_channels = channels
        gfp.in_samplerate = sampleRate
        gfp.out_samplerate = sampleRate
        gfp.brate = bitrateKbps
        gfp.mode = if (channels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        gfp.quality = 5 // fast & crisp quality
        gfp.bWriteVbrTag = false
        gfp.VBR = VbrMode.vbr_off
        if (lame.lame_init_params(gfp) < 0) {
            throw IOException("Không khởi tạo được bộ mã hóa MP3 LAME")
        }

        val chunk = 4096
        val leftInt = IntArray(chunk)
        val rightInt = IntArray(chunk)
        val mp3Buf = ByteArray((1.25 * chunk + 7200).toInt())

        FileOutputStream(outFile).use { fos ->
            var offset = 0
            while (offset < left.size) {
                val n = min(chunk, left.size - offset)
                for (i in 0 until n) {
                    // jump3r lame_encode_buffer_int scales by 1/65536 -> left-justify 16-bit PCM << 16
                    leftInt[i] = (left[offset + i].coerceIn(-1f, 1f) * 32767f).toInt() shl 16
                    rightInt[i] = if (right != null) {
                        (right[offset + i].coerceIn(-1f, 1f) * 32767f).toInt() shl 16
                    } else {
                        leftInt[i]
                    }
                }
                val encoded = lame.lame_encode_buffer_int(gfp, leftInt, rightInt, n, mp3Buf, 0, mp3Buf.size)
                if (encoded > 0) fos.write(mp3Buf, 0, encoded)
                offset += n
                onProgress?.invoke(offset.toFloat() / left.size.coerceAtLeast(1).toFloat())
            }
            val flushed = lame.lame_encode_flush(gfp, mp3Buf, 0, mp3Buf.size)
            if (flushed > 0) fos.write(mp3Buf, 0, flushed)
        }
        lame.lame_close(gfp)
    }

    /**
     * Hardware-accelerated M4A (AAC-LC in MP4 container) encoder via Android MediaCodec + MediaMuxer.
     */
    private fun encodeM4a(
        left: FloatArray,
        right: FloatArray?,
        sampleRate: Int,
        bitRateBps: Int,
        outFile: File,
    ) {
        val channels = if (right != null) 2 else 1
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false
        val info = MediaCodec.BufferInfo()
        val totalFrames = left.size
        var framePos = 0
        var inputDone = false
        var outputDone = false

        try {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (framePos >= totalFrames) {
                            encoder.queueInputBuffer(inIdx, 0, 0, (framePos * 1_000_000L) / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val maxFrames = inBuf.remaining() / (2 * channels)
                            val count = min(maxFrames, totalFrames - framePos)
                            val bb = inBuf.order(ByteOrder.LITTLE_ENDIAN)
                            for (i in 0 until count) {
                                bb.putShort((left[framePos + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                                if (right != null) {
                                    bb.putShort((right[framePos + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                                }
                            }
                            val ptsUs = (framePos * 1_000_000L) / sampleRate
                            encoder.queueInputBuffer(inIdx, 0, count * 2 * channels, ptsUs, 0)
                            framePos += count
                        }
                    }
                }

                val outIdx = encoder.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIdx)!!
                        if (info.size > 0 && muxerStarted && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0)) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIndex, outBuf, info)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun saveAudioToMusic(context: Context, sourceFile: File, fileName: String, mime: String): Pair<Uri, String>? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, mime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Mrcut")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { inp -> inp.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri to "Music/Mrcut/$fileName"
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "Mrcut",
                ).apply { mkdirs() }
                val dest = File(dir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                Uri.fromFile(dest) to dest.absolutePath
            }
        }.getOrNull()
    }
}
