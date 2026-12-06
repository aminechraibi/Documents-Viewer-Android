# Documents Viewer ProGuard / R8 Rules
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Kotlinx Serialization
-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.**$$serializer { *; }
-keepclassmembers class com.example.** {
    *** Companion;
}

# Sora Editor & TM4E
-keep class io.github.rosemoe.sora.** { *; }
-keep class org.eclipse.tm4e.** { *; }
-dontwarn kotlin.Cloneable$DefaultImpls

# Readium Kotlin Toolkit
-keep class org.readium.** { *; }
-dontwarn org.readium.**

# jsoup & CommonMark & Commons CSV
-keep class org.jsoup.** { *; }
-keep class org.commonmark.** { *; }
-keep class org.apache.commons.csv.** { *; }

# Keep @JavascriptInterface bridge methods for offline Office WebView rendering
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.example.features.viewer.OfficeViewerBridge {
    @android.webkit.JavascriptInterface <methods>;
}
