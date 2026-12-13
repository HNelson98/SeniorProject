# Tink and ML Kit ship their own consumer rules. These silence optional annotation
# and integration classes Tink references but UrbanSafe never uses.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn com.google.api.client.**
-dontwarn org.joda.time.**
-dontwarn com.google.j2objc.annotations.**

# Keep stack traces readable in bug reports without exposing names elsewhere.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
