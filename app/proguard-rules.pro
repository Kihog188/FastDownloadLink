# R8 rules for the release build.
# AndroidX, Room, Hilt/Dagger, Coroutines and kotlinx.serialization ship their own consumer rules;
# the rules below cover what those do not.

# Keep readable stack traces for the local error log, but hide source file names.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ---- youtubedl-android 0.18.1 ----
# The AARs ship no consumer rules. The library maps yt-dlp JSON into its model classes with Jackson
# (reflection on fields/getters) and extracts the bundled Python/FFmpeg zips with Commons Compress.
# Same rules as the upstream library/proguard-rules.pro.
-keep class com.yausername.** { *; }
-keep class org.apache.commons.compress.archivers.zip.** { *; }

# Jackson databind (pulled in by youtubedl-android).
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.fasterxml.jackson.annotation.** { *; }
-keepclassmembers class * {
    @com.fasterxml.jackson.annotation.* <fields>;
    @com.fasterxml.jackson.annotation.* <init>(...);
    @com.fasterxml.jackson.annotation.* <methods>;
}
-dontwarn com.fasterxml.jackson.databind.**
-dontwarn java.beans.**
-dontwarn org.w3c.dom.bootstrap.DOMImplementationRegistry

# Commons Compress / Commons IO optional dependencies that are not on Android.
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**

# ---- kotlinx.serialization ----
# The library's bundled rules cover generated serializers; keep the app's own @Serializable classes
# (yt-dlp DTOs and type-safe navigation routes) and their companions explicitly.
-keepclassmembers @kotlinx.serialization.Serializable class com.fdv.videodownloader.** {
    static ** Companion;
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.fdv.videodownloader.**$$serializer { *; }

# ---- Navigation Compose type-safe routes ----
# Enum route arguments are resolved at runtime with Class.forName(serialName), so their names must survive R8
# (otherwise: "Cannot find class with name ...DownloadsStartTab" on launch). Keep route-argument enums in the
# feature navigation packages.
-keep enum com.fdv.videodownloader.feature.*.navigation.* { *; }
