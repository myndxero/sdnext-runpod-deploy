-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.sdnext.runpod.data.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
