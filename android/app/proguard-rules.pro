# Reglas ProGuard / R8 para IA-Cam (LiteRT, OpenCV/dartcv4, Sherpa-ONNX, CameraX y Flutter)

-keep class io.flutter.app.** { *; }
-keep class io.flutter.plugin.** { *; }
-keep class io.flutter.util.** { *; }
-keep class io.flutter.view.** { *; }
-keep class io.flutter.** { *; }
-keep class io.flutter.plugins.** { *; }

# LiteRT / TensorFlow Lite & GPU Accelerator
-keep class com.google.ai.edge.litert.** { *; }
-keep class org.tensorflow.lite.** { *; }
-dontwarn com.google.ai.edge.litert.**
-dontwarn org.tensorflow.lite.**

# Sherpa-ONNX & JNI bindings
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# OpenCV / dartcv4 FFI native wrappers
-keep class org.opencv.** { *; }
-dontwarn org.opencv.**

# CameraX / Record / Secure Storage
-keep class androidx.camera.** { *; }
-keep class com.llfbandit.record.** { *; }
-keep class com.it_nomads.fluttersecurestorage.** { *; }
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**

# Componentes diferidos de Play Store (no usados en modo 100% offline)
-dontwarn com.google.android.play.core.**
