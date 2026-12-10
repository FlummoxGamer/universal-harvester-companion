# =============================================================================
# R8 / ProGuard Rules — UH Browser Release Optimization
# Preserves JNI, reflection, Room, WorkManager, Navigation, and WebView bridges
# while allowing R8 to strip dead code and optimize hot startup paths.
# =============================================================================

# Preserve line numbers for clean crash reports in Safe Mode / XCrash
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,*Annotation*,JavascriptInterface

# App WebView JavascriptInterface bridges
-keepclassmembers class app.harvester.companion.** {
    @android.webkit.JavascriptInterface <methods>;
}

# AndroidX @Keep annotation
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Navigation Fragments & custom Views inflated via XML
-keep public class app.harvester.companion.** extends androidx.fragment.app.Fragment {
    public <init>();
}
-keep public class app.harvester.companion.** extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# WorkManager workers (CleanupWorker, UhShieldUpdateWorker, StorageMaintenanceWorker, etc.)
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.InputMerger {
    public <init>();
}

# Room Database, Entities, DAOs, and KSP-generated implementations
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class app.harvester.companion.data.**_Impl { *; }
-dontwarn androidx.room.paging.**

# GeckoView & Mozilla Android Components (targeted JNI, reflection, and JNA keep rules)
-keep class org.mozilla.geckoview.** { *; }
-keep class org.mozilla.gecko.** { *; }
-keep class mozilla.components.browser.engine.gecko.** { *; }
-keep class mozilla.components.feature.addons.** { *; }
-keep class mozilla.components.support.webextensions.** { *; }
-keep class mozilla.appservices.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * implements com.sun.jna.Structure {
    public <fields>;
    public <init>(...);
}
-keepclassmembers class mozilla.components.browser.engine.gecko.GeckoEngineSession {
    *** geckoSession;
}
-dontwarn org.mozilla.geckoview.**
-dontwarn org.mozilla.gecko.**
-dontwarn mozilla.components.**
-dontwarn mozilla.appservices.**
-dontwarn com.sun.jna.**

# Native crash handler (XCrash)
-keep class xcrash.** { *; }
-dontwarn xcrash.**

# FFmpegKit JNI bindings
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**

# ML Kit on-device Latin OCR and Language ID (supplements AAR consumer rules)
-keep class com.google.mlkit.vision.text.** { *; }
-keep class com.google.mlkit.nl.languageid.** { *; }
-keep class com.google.mlkit.common.internal.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# OkHttp / Okio / Coil optional platform providers
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.**
-dontwarn coil.**

# Media3 / ExoPlayer (relies on Media3 consumer ProGuard rules + keeps core video renderer hooks)
-keep class androidx.media3.exoplayer.video.** { <init>(...); }
-keep class androidx.media3.exoplayer.mediacodec.** { <init>(...); }
-dontwarn androidx.media3.**

# Kotlin coroutines & Parcelables
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# LeakCanary & Shark (dev flavor optimized release builds)
-keep class leakcanary.** { *; }
-keep class shark.** { *; }
-dontwarn leakcanary.**
-dontwarn shark.**

