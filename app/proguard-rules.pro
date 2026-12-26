# ProGuard rules for IPTV Hub TV
-keepattributes *Annotation*
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep class com.iptvhub.tv.data.model.** { *; }
