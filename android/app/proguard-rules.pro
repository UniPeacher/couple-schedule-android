# Keep Room entities & generated implementations
-keep class com.unipeacher.schedule.local.data.** { *; }
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# Keep Gson models & sync protocol envelopes
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.unipeacher.schedule.local.sync.** { *; }
-keep class com.unipeacher.schedule.local.backup.** { *; }
-keep class com.google.gson.** { *; }

# Keep WebView JavascriptInterface methods
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# ZXing
-keep class com.google.zxing.** { *; }
-keep class com.journeyapps.barcodescanner.** { *; }
-dontwarn com.journeyapps.barcodescanner.**

# Tink / EncryptedSharedPreferences
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
