# Raijin ProGuard rules

# Kotlin coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** { volatile <fields>; }

# Room — keep entity and DAO names for schema export
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keepclassmembers @androidx.room.Entity class * { *; }

# Moshi — keep JSON model classes
-keepclassmembers class * {
    @com.squareup.moshi.FromJson *;
    @com.squareup.moshi.ToJson *;
}

# VO-2: JNI entry points for on-device Whisper
-keep class com.raijin.app.audio.WhisperNative { native <methods>; }

# On-device Kokoro voice & Sherpa wake-word engine: called from native code
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class com.raijin.app.audio.SherpaKokoroSynth { *; }
-keep class com.raijin.app.wake.SherpaKeywordEngine { *; }
