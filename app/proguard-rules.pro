# Keep @JavascriptInterface-annotated methods (called from injected page JS).
-keepclassmembers class ai.opencode.android.platform.OcPlatformBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# WebView JS bridge is looked up by name at runtime.
-keep class ai.opencode.android.platform.** { *; }