# Mrcut R8 rules
-keep class com.mrcut.editor.MainActivity { *; }

# Media3 / ExoPlayer / Transformer reflection & GL shaders
-keep class androidx.media3.effect.** { *; }
-keep class androidx.media3.transformer.** { *; }
-dontwarn androidx.media3.**

# ONNX Runtime (VieNeu-TTS v3 Nano from BongAI base)
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
