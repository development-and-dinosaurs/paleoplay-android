# Keep Kotlinx Serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class uk.co.developmentanddinosaurs.paleoplay.data.**$$serializer { *; }
-keepclassmembers class uk.co.developmentanddinosaurs.paleoplay.data.** {
    *** Companion;
}
-keepclasseswithmembers class uk.co.developmentanddinosaurs.paleoplay.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
