# kotlinx.serialization: keep generated serializers for @Serializable classes.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class io.edgepulse.** {
    *** Companion;
}
-keepclasseswithmembers class io.edgepulse.** {
    kotlinx.serialization.KSerializer serializer(...);
}
