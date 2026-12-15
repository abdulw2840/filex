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

# sora-editor TextMate: grammars/themes are parsed reflectively (gson) at runtime.
-keep class org.eclipse.tm4e.** { *; }
-keep class io.github.rosemoe.sora.langs.textmate.** { *; }
-keep class org.joni.** { *; }
-keep class org.jcodings.** { *; }
-dontwarn org.eclipse.tm4e.**
-dontwarn org.jcodings.**
-dontwarn org.joni.**
-dontwarn org.snakeyaml.**
-dontwarn com.google.errorprone.annotations.**

# APKS -> APK merge (ARSCLib) and signing (apksig) use reflection/service loading.
-keep class com.reandroid.** { *; }
-keep class com.android.apksig.** { *; }
-dontwarn com.reandroid.**
-dontwarn com.android.apksig.**

# pdfbox-android loads fonts/resources and some classes reflectively.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.tom_roush.**
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**

# media3 UI views are inflated from XML (exo_player_view); R8 stripped their (Context, AttributeSet) constructors -> crash on video open.
-keep class androidx.media3.ui.** { *; }
-keep class androidx.media3.exoplayer.** { <init>(...); }
