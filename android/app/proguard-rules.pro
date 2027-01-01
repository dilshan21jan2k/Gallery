-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.api.client.**
-dontwarn org.joda.time.**
-dontwarn javax.annotation.**
# its native part looks these up by name
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
