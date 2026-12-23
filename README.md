# Mrcut — Trình chỉnh sửa video phong cách CapCut cho Android

**Mrcut** (`com.mrcut.editor`) là ứng dụng chỉnh sửa video native Android (Kotlin + Jetpack Compose + AndroidX Media3 + ONNX Runtime) phong cách CapCut, tích hợp lồng tiếng AI offline từ nền tảng **Bóng AI (VieNeu-TTS v3 Nano)**, Auto-Sub, Dịch AI theo ngữ cảnh và tối ưu 120Hz LTPO cho Android 17.

## Tính năng nổi bật (v1.8.0)

### 🎧 Xưởng MP3 & Clone Giọng (Mới v1.8.0)
- **Đổi đuôi Video → `.MP3` / `.WAV` / `.M4A`**: xuất MP3 thật bằng bộ mã hóa LAME (`jump3r`), WAV 16-bit lossless, và M4A (AAC-LC phần cứng `MediaCodec`).
- **Chuẩn hóa Clone giọng 1 chạm**: tự động lọc khoảng lặng đầu/cuối, chuyển mono 24 kHz và cân bằng âm lượng (-1 dB), kèm nút **🧬 Dùng file này để Clone giọng VieNeu ngay**.
- **Cắt MP3 / Audio theo Sóng âm**: nghe thử trực tiếp và kéo thanh chọn chính xác khoảng thời gian muốn cắt.
- **Nén MP3 (64 / 96 / 128 / 192 kbps)**: giảm dung lượng MP3 nhanh chóng, hiển thị dung lượng trước/sau & `% giảm`, tự lưu vào `Music/Mrcut/`.

### 🎬 Chỉnh sửa Video & Timeline đa track
- **Multi-track Timeline trực quan**: dải khung hình video (filmstrip), **kéo cắt trực tiếp 2 đầu clip (Direct Trim Handles)**, nút chuyển cảnh giữa clip (**Mờ đen / Chớp trắng / Phóng to**), track Văn bản/Nhãn dán, track Nhạc nền (BGM) và track Giọng nói độc lập có **biểu đồ sóng âm thật (Audio Waveform)**.
- **Công cụ cắt ghép đầy đủ**: Tách clip tại đầu phát (Split), cắt ngắn, tốc độ (`0.25x – 3.0x`), âm lượng (`0 – 200%`) / tắt tiếng, xoay 90°, lật ngang, nhân bản, đổi thứ tự, hoàn tác / làm lại (Undo/Redo).
- **Lớp phủ Ảnh / Logo / Watermark (PIP)**: chèn ảnh PNG/JPG, kéo thả vị trí, chỉnh kích thước & độ mờ (Opacity).
- **Màu sắc & Khung hình**: 10 bộ lọc màu + chỉnh Độ sáng / Tương phản / Bão hòa, 5 tỷ lệ khung hình (`Gốc`, `9:16`, `16:9`, `1:1`, `4:5`) + chế độ tràn viền không vạch đen.
- **Xuất MP4 tăng tốc phần cứng (Media3 Transformer)**: 480P / 720P / 1080P, 24 / 30 / 60 fps, lưu thẳng vào `Movies/Mrcut/` + chụp Ảnh bìa HD lưu vào `Pictures/Mrcut/`.

### 🎙️ Giọng AI (Bóng AI) & Âm thanh
- **VieNeu-TTS v3 Nano Offline (ONNX Runtime CPU, 24 kHz)**: 11 giọng đọc Việt tự nhiên + **Clone giọng từ MP3/M4A/WAV offline**, tải model theo yêu cầu từ Hugging Face (`pnnbao-ump/VieNeu-TTS-v3-Nano`).
- **Giọng máy Android (System TTS)** dùng ngay không cần tải model + **Thu âm trực tiếp trên Timeline** (`VoiceRecorder`).
- **Auto-Ducking 25%**: tự động hạ nhạc nền khi giọng AI hoặc giọng thu âm phát (đồng bộ cả xem trước lẫn xuất MP4).
- **Kho 6 hiệu ứng âm thanh (SFX)** tạo bằng DSP tích hợp sẵn (*Whoosh, Pop, Ding!, Beep, Bass Drop, Click*).

### ⚡ Auto-Sub, Dịch AI & Sub Karaoke
- **3 chế độ Auto-Sub từ âm thanh video**:
  - **Whisper Tiny (~55 MB) / Whisper Base (~105 MB) ONNX Offline** tích hợp **Energy VAD** lọc nhạc nền & chống lặp chữ ảo.
  - **Gemini Audio (1 API Key duy nhất)** cho cả nghe video lẫn dịch AI.
  - **Groq (`whisper-large-v3-turbo`) / OpenAI (`whisper-1`)**.
- **Dịch AI theo ngữ cảnh toàn bài**: hỗ trợ **Gemini / Groq / OpenAI / Google GTX (miễn phí)**, tự động gọi `/models` cập nhật model mới nhất khi có API Key, kèm **4 Phong cách dịch** (*Vlog/TikTok, Phim/Truyện, Công nghệ, Tin tức*) và **Từ điển tên riêng (Glossary)**.
- **1 chạm Auto-Dubbing**: tự tách lời thoại → dịch → hạ tiếng gốc video còn 10% → lồng giọng VieNeu AI khớp từng giây.
- **Sub Karaoke tô màu từng từ**, 4 Font + 8 Màu chữ tự do, 5 Preset Sub 1 chạm, Find & Replace, Subtitle Refiner, nhập/xuất `.SRT` và **AI Gợi ý Tiêu đề & Hashtag**.

### ⚡ Tối ưu hiệu năng 120Hz (Android 17 · Vivo X200 Pro 12/256)
- Khóa tần số quét 120Hz LTPO (`preferredDisplayModeId` + `VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF`), vòng lặp phát khóa VSYNC `withFrameMillis`, back-buffer 15 giây cho tua ngược tức thì, LRU thumbnail cache động 48 MB, ONNX 6 luồng, Predictive Back và Spring Physics.

## Cài đặt & Build
- Tải file APK ký sẵn tại mục **Releases** (`Mrcut-v1.7.0.apk`).
- Hoặc tự build từ mã nguồn (JDK 17+, Android SDK 36):
  ```bash
  gradle --no-daemon assembleRelease
  ```
