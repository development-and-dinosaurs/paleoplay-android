# Keep Kotlinx Serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.developmentanddinosaurs.paleoplay.data.**$$serializer { *; }
-keepclassmembers class com.developmentanddinosaurs.paleoplay.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.developmentanddinosaurs.paleoplay.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
