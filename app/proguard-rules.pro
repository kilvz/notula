# Keep whisper JNI entry points
-keep class id.notula.app.stt.WhisperLib { *; }
-keepclasseswithmembernames class * { native <methods>; }

# sherpa-onnx JNI reads Kotlin configuration fields/reflection by original names
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Keep app enum class names (used for preference serialization)
-keepnames class id.notula.app.** extends java.lang.Enum
