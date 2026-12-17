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
