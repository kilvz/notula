# Keep whisper JNI entry points
-keep class id.notula.app.stt.WhisperLib { *; }
-keepclasseswithmembernames class * { native <methods>; }
