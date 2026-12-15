# Libraries ship their own consumer rules; keep this file small on purpose.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep class com.topjohnwu.superuser.** { *; }

# Archive libraries: optional codecs / desktop-only classes referenced but never used on Android.
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn net.lingala.zip4j.**
-dontwarn com.github.junrar.**
-dontwarn org.objectweb.asm.**
-dontwarn org.brotli.**
-dontwarn com.github.luben.zstd.**
-dontwarn javax.**
-dontwarn java.nio.file.**
-keep class org.apache.commons.compress.archivers.** { *; }
-keep class org.apache.commons.compress.compressors.** { *; }
-keep class com.github.junrar.** { *; }
