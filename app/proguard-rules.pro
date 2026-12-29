# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Preserve JavaScript bridge methods invoked by the embedded YouTube IFrame player
-keepclassmembers class com.example.player.YouTubePlayerController$PlayerBridge {
    @android.webkit.JavascriptInterface <methods>;
    public *;
}

# Preserve Room entities and generated database helpers
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keepclassmembers class * {
    @androidx.annotation.Keep <methods>;
}

# Preserve runtime annotations and readable stack traces
-keepattributes *Annotation*
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
