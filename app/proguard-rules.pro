# Plexoh ProGuard / R8 rules
-keep class org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**

# NewPipeExtractor & Rhino / JSoup / Protobuf
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.jsoup.**
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.protobuf.**

# youtubedl-android, FFmpeg y dependencias internas (Apache Commons)
-keep class com.yausername.** { *; }
-dontwarn com.yausername.**
-keep class org.apache.commons.io.** { *; }
-dontwarn org.apache.commons.io.**
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**

# Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Room & Hilt / Coroutines
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <init>(...);
}
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Modelos de datos y entidades de Plexoh
-keep class com.cdgapp.plexoh.data.** { *; }
-keep class com.cdgapp.plexoh.domain.model.** { *; }

# Interfaces JavaScript del WebView
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
