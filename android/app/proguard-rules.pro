# Keep kotlinx.serialization serializers for ThemePack models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.hipuppy.theme.**$$serializer { *; }
-keepclassmembers class app.hipuppy.theme.** {
    *** Companion;
}
-keepclasseswithmembers class app.hipuppy.theme.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# JNA + UniFFI bindings (hipuppy-core): JNA reflects over Structure fields
# and Callback/Library interfaces, so nothing in them may be renamed.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**
-keep class uniffi.hipuppy_core.** { *; }

# kotlinx.serialization models for the API and app data.
-keep,includedescriptorclasses class app.hipuppy.**$$serializer { *; }
-keepclassmembers class app.hipuppy.** {
    *** Companion;
}
-keepclasseswithmembers class app.hipuppy.** {
    kotlinx.serialization.KSerializer serializer(...);
}
