# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

-keeppackagenames org.jsoup.nodes
-keep class com.RobinNotBad.BiliClient.** {*;}
-keep class tv.danmaku.ijk.media.** {*;}
# isoparser-default.properties names the box implementations and their constructors.
-keep class * implements com.coremedia.iso.boxes.Box { *; }
-keep class com.netease.hearttouch.brotlij.** {*;}

-keepattributes *Annotation*
-keepclassmembers class * {
    @org.greenrobot.eventbus.Subscribe <methods>;
}
-keep enum org.greenrobot.eventbus.ThreadMode { *; }
# Only required if you use AsyncExecutor
-keepclassmembers class * extends org.greenrobot.eventbus.util.ThrowableFailureEvent {
    <init>(java.lang.Throwable);
}

# 抛出异常时保留代码行号 
-keepattributes SourceFile,LineNumberTable

-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
}
# Keep the API23 media adapter isolated from Android4.x class verification.
-keep class tv.danmaku.ijk.media.player.AndroidMediaPlayer$MediaDataSourceApi23 { *; }
