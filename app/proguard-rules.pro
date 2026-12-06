# Keep whisper JNI entry points
-keep class id.notula.app.stt.WhisperLib { *; }
-keepclasseswithmembernames class * { native <methods>; }

# sherpa-onnx JNI membaca field/refleksi konfigurasi dengan nama asli Kotlin
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepnames class * extends java.lang.Enum
