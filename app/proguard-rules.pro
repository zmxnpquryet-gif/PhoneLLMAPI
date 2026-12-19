# PocketLLM API / PhoneLLMAPI R8 & ProGuard rules

# Preserve annotations, generics, and inner classes needed by serialization/coroutines/Ktor
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations

# ---------------------------------------------------------------------------
# Native JNI (libpocketllm_jni.so -> NativeLlamaBridge & NativeTokenCallback)
# ---------------------------------------------------------------------------
-keep class com.pocketllm.api.jni.** { *; }
-keep class com.pocketllm.api.engine.NativeTokenCallback { *; }
-keep interface com.pocketllm.api.engine.NativeTokenCallback { *; }
-keep class * implements com.pocketllm.api.engine.NativeTokenCallback { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# ---------------------------------------------------------------------------
# Shizuku UserService (instantiated via reflection in UID 2000 process) + AIDL
# ---------------------------------------------------------------------------
-keep class com.pocketllm.api.shizuku.** { *; }
-keep interface com.pocketllm.api.shizuku.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class * extends android.os.Binder { *; }
-keep class * implements android.os.IInterface { *; }

# ---------------------------------------------------------------------------
# kotlinx.serialization DTOs (Ollama + OpenAI wire protocol)
# ---------------------------------------------------------------------------
-dontnote kotlinx.serialization.AnnotationsKt
-keep class com.pocketllm.api.protocol.** { *; }
-keep,includedescriptorclasses class com.pocketllm.api.protocol.**$$serializer { *; }
-keepclassmembers class * implements kotlinx.serialization.KSerializer { *; }
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---------------------------------------------------------------------------
# Ktor Server CIO & OkHttp optional JVM runtime probes
# ---------------------------------------------------------------------------
-keep class io.ktor.server.cio.** { *; }
-keep class io.ktor.server.engine.** { *; }
-keep class io.ktor.serialization.kotlinx.json.** { *; }
-keep class * implements io.ktor.server.engine.ApplicationEngineFactory { *; }

-dontwarn io.ktor.**
-dontwarn org.slf4j.**
-dontwarn ch.qos.logback.**
-dontwarn javax.naming.**
-dontwarn javax.management.**
-dontwarn java.lang.management.**
-dontwarn java.lang.instrument.**
-dontwarn sun.misc.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.sun.jna.**
-dontwarn kotlinx.coroutines.debug.**
