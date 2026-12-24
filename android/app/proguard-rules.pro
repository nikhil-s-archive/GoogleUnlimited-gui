# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.googleunlimited.app.model.**$$serializer { *; }
-keepclassmembers class com.googleunlimited.app.model.** {
    *** Companion;
}

# Keep WebView JS interface if ever used
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Tink (via androidx.security:security-crypto) references compile-time ErrorProne annotations
-dontwarn com.google.errorprone.annotations.**

