# PocketLLM API ProGuard / R8 rules
-keep class com.pocketllm.api.jni.** { *; }
-keep class com.pocketllm.api.shizuku.** { *; }
-keep interface com.pocketllm.api.shizuku.** { *; }
-keep class rikka.shizuku.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepclassmembers class * implements kotlinx.serialization.KSerializer { *; }
