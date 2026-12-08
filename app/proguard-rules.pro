# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keep,includedescriptorclasses class app.photocompressor.**$$serializer { *; }
-keepclassmembers class app.photocompressor.** { *** Companion; }
-keepclasseswithmembers class app.photocompressor.** { kotlinx.serialization.KSerializer serializer(...); }
