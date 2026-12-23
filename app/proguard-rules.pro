# ProGuard & R8 Optimization Rules for OG Music Player

# Line numbers and annotations for diagnostics
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*,EnclosingMethod,InnerClasses
-renamesourcefileattribute SourceFile

-allowaccessmodification
-repackageclasses ''
-optimizationpasses 5

-keep class kotlin.Metadata { *; }
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ========================================================
# 1. Media3 / ExoPlayer & NextLib FFmpeg Pipeline
# ========================================================
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class io.github.anilbeesetti.nextlib.** { *; }
-keep class com.skt.music.service.MusicService { *; }
-keep class androidx.media.session.MediaButtonReceiver { *; }
-dontwarn androidx.media3.**
-dontwarn androidx.media.**

# ========================================================
# 2. Coil Image Loading warnings
# ========================================================
-dontwarn coil.**

# ========================================================
# 3. Room Database & Local DAOs
# ========================================================
-keep class androidx.room.RoomDatabase { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class com.skt.music.data.local.entity.** { *; }
-keep class com.skt.music.data.local.dao.** { *; }
-keep class com.skt.music.data.local.database.** { *; }

# ========================================================
# 4. Moshi JSON Serialization & Remote Models
# ========================================================
-keepclassmembers class * {
    @com.squareup.moshi.Json *;
    @com.squareup.moshi.JsonQualifier *;
}
-keep class com.skt.music.data.remote.** { *; }

# ========================================================
# 5. Kotlin Coroutines
# ========================================================
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# ========================================================
# 6. Home Screen AppWidget & BroadcastReceivers
# ========================================================
-keep class com.skt.music.widget.** { *; }
-keepclassmembers class com.skt.music.widget.** { *; }

# Keep RemoteViews setter targets invoked by method name
-keepclassmembers class * extends android.view.View {
    public void setColorFilter(int);
    public void setImageAlpha(int);
    public void setImageTintList(android.content.res.ColorStateList);
    public void setProgressTintList(android.content.res.ColorStateList);
    public void setAutoStart(boolean);
    public void setDisplayedChild(int);
}

# ========================================================
# 7. Settings, Enums & Optional Warnings
# ========================================================
-dontwarn org.json.**

-keep enum com.skt.music.redesign.PlayerLayout { *; }
-keep enum com.skt.music.redesign.ProgressStyle { *; }
-keep enum com.skt.music.redesign.LineAnim { *; }
-keep enum com.skt.music.widget.WidgetTheme { *; }
-keep enum com.skt.music.ui.theme.AppTheme { *; }
-keep enum com.skt.music.data.repository.ArtColorMode { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep class com.skt.music.redesign.SktSettings { *; }

# Keep optional serialization/reflection warnings quiet under R8
-dontwarn kotlinx.serialization.**

# Strip verbose and debug logs
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
