-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.acopioscan.app.bridge.** { *; }
-keep class org.tensorflow.lite.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep class com.google.ar.core.** { *; }
-dontwarn org.tensorflow.lite.gpu.**
-dontwarn com.google.ai.edge.litert.**
-dontwarn com.google.ar.core.**
