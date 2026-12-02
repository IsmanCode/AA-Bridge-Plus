# Keep @JavascriptInterface methods so the WebView JS bridge survives R8.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Preference XML uses reflection to find PreferenceFragmentCompat subclasses.
-keep class dev.caraalink.settings.** { *; }

# AppSettings enum classes referenced by name in SharedPreferences.
-keepclassmembers enum dev.caraalink.** { *; }
